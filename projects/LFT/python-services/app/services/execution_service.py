"""
Restricted DEMO order execution.

Disabled by default. Every POST passes the guards (in order) before ANY MT5 trade call:
  1. LFT_EXECUTION_ENABLED == "true"
  2. X-LFT-Execution-Token header == LFT_EXECUTION_TOKEN (constant time; unset token rejects all)
  3. connected "login@server" is in LFT_EXECUTION_ALLOWED_ACCOUNTS
  4. account trade_mode == DEMO
  5. kill file LFT_EXECUTION_KILL_FILE does not exist

order_send is NEVER retried. Ambiguous outcomes are UNCERTAIN and must be resolved with lookup().
The token is never logged, journaled or returned. Configuration is read from the environment at call time.
"""
from __future__ import annotations

import hmac
import json
import logging
import os
import threading
import time
from datetime import datetime, timezone
from decimal import ROUND_HALF_EVEN, Decimal
from pathlib import Path
from typing import Any

from app.models.execution import (
    ExecutionResult,
    ExecutionStatusResponse,
    OrderCheckResponse,
    OrderRequest,
)
from app.mt5.connection import Mt5ConnectionManager
from app.services.account_service import AccountService, Mt5Unavailable, as_list, dec
from app.services.candle_service import mt5_price

logger = logging.getLogger(__name__)

try:
    import MetaTrader5 as mt5
except ImportError:  # pragma: no cover
    mt5 = None  # type: ignore[assignment]

_SERVICE_DIR = Path(__file__).resolve().parents[2]
_LOCK = threading.RLock()  # serialises execution so idempotency lookups cannot race

RET_PLACED, RET_DONE, RET_DONE_PARTIAL = 10008, 10009, 10010
AMBIGUOUS_RETCODES = {10008, 10011, 10012, 10031}  # PLACED, ERROR, TIMEOUT, CONNECTION
RETCODE_NAMES = {
    0: "OK", 10004: "REQUOTE", 10006: "REJECT", 10007: "CANCEL", 10008: "PLACED", 10009: "DONE",
    10010: "DONE_PARTIAL", 10011: "ERROR", 10012: "TIMEOUT", 10013: "INVALID", 10014: "INVALID_VOLUME",
    10015: "INVALID_PRICE", 10016: "INVALID_STOPS", 10017: "TRADE_DISABLED", 10018: "MARKET_CLOSED",
    10019: "NO_MONEY", 10020: "PRICE_CHANGED", 10021: "PRICE_OFF", 10022: "INVALID_EXPIRATION",
    10023: "ORDER_CHANGED", 10024: "TOO_MANY_REQUESTS", 10025: "NO_CHANGES", 10026: "SERVER_DISABLES_AT",
    10027: "CLIENT_DISABLES_AT", 10028: "LOCKED", 10029: "FROZEN", 10030: "INVALID_FILL",
    10031: "CONNECTION", 10032: "ONLY_REAL", 10033: "LIMIT_ORDERS", 10034: "LIMIT_VOLUME",
    10035: "INVALID_ORDER", 10036: "POSITION_CLOSED",
}


class ExecutionForbidden(Exception):
    def __init__(self, reasons: list[str]) -> None:
        super().__init__("; ".join(reasons))
        self.reasons = reasons


class _Invalid(Exception):
    def __init__(self, reasons: list[str]) -> None:
        super().__init__("; ".join(reasons))
        self.reasons = reasons


# ── configuration (env read at call time) ─────────────────────────────────────

def _enabled() -> bool:
    return os.environ.get("LFT_EXECUTION_ENABLED", "").strip().lower() == "true"


def _token() -> str:
    return os.environ.get("LFT_EXECUTION_TOKEN", "")


def _allowed_accounts() -> list[str]:
    return [a.strip() for a in os.environ.get("LFT_EXECUTION_ALLOWED_ACCOUNTS", "").split(",") if a.strip()]


def _kill_file() -> Path:
    v = os.environ.get("LFT_EXECUTION_KILL_FILE", "").strip()
    return Path(v) if v else _SERVICE_DIR / "EXECUTION_KILL"


def _journal_path() -> Path:
    v = os.environ.get("LFT_EXECUTION_JOURNAL", "").strip()
    return Path(v) if v else _SERVICE_DIR / "data" / "execution_journal.jsonl"


def journal(event: str, client_order_id: str | None, data: Any) -> None:
    """Append one JSON line. Raises OSError on failure (callers decide). Never contains the token."""
    path = _journal_path()
    path.parent.mkdir(parents=True, exist_ok=True)
    rec = {
        "ts": datetime.now(timezone.utc).isoformat(),
        "event": event,
        "client_order_id": client_order_id,
        "data": data,
    }
    line = json.dumps(rec, default=str, ensure_ascii=False)
    with _LOCK, open(path, "a", encoding="utf-8") as fh:
        fh.write(line + "\n")
        fh.flush()
        os.fsync(fh.fileno())


def _try_journal(event: str, cid: str | None, data: Any) -> None:
    try:
        journal(event, cid, data)
    except Exception as exc:
        logger.error("Execution journal write failed (%s): %s", event, type(exc).__name__)


def _rname(code: Any) -> str | None:
    try:
        return RETCODE_NAMES.get(int(code), f"RETCODE_{int(code)}")
    except Exception:
        return None


def _opt_int(v: Any) -> int | None:
    try:
        return None if v is None else int(v)
    except Exception:
        return None


class ExecutionService:
    def __init__(self, connection: Mt5ConnectionManager, account_service: AccountService | None = None) -> None:
        self._connection = connection
        self._accounts = account_service or AccountService(connection)

    # ── guards ───────────────────────────────────────────────────────────────

    def check_guards(self, token_header: str | None) -> list[str]:
        """Return [] when all guards pass, else a single-element list with the FIRST failing guard."""
        if not _enabled():
            return ["Execution is disabled (LFT_EXECUTION_ENABLED is not 'true')."]
        configured = _token()
        if not configured or token_header is None or not hmac.compare_digest(
            token_header.encode("utf-8"), configured.encode("utf-8")
        ):
            return ["Execution token missing or invalid."]
        try:
            acct = self._accounts.get_account()
        except Mt5Unavailable:
            return ["Connected account cannot be determined (MT5 unavailable)."]
        # MT5 permissions must be explicitly true; missing/unknown values fail closed.
        if acct.trade_allowed is not True:
            return ["MT5 account trade_allowed is not true."]
        if acct.trade_expert is not True:
            return ["MT5 account trade_expert is not true."]
        key = f"{acct.login}@{acct.server}"
        if key.casefold() not in {a.casefold() for a in _allowed_accounts()}:
            return [f"Account {key} is not in LFT_EXECUTION_ALLOWED_ACCOUNTS."]
        if acct.trade_mode != "DEMO":
            return [f"Account trade_mode is {acct.trade_mode}; only DEMO is permitted."]
        if _kill_file().exists():
            return ["Execution kill file is present."]
        return []

    def get_status(self) -> ExecutionStatusResponse:
        """Never returns the token. `allowed` covers every guard except the per-request token value."""
        reasons: list[str] = []
        if not _enabled():
            reasons.append("Execution is disabled (LFT_EXECUTION_ENABLED is not 'true').")
        if not _token():
            reasons.append("Execution token is not configured.")
        login = server = mode = None
        try:
            acct = self._accounts.get_account()
            login, server, mode = acct.login, acct.server, acct.trade_mode
            key = f"{login}@{server}"
            if key.casefold() not in {a.casefold() for a in _allowed_accounts()}:
                reasons.append(f"Account {key} is not in LFT_EXECUTION_ALLOWED_ACCOUNTS.")
            if acct.trade_allowed is not True:
                reasons.append("MT5 account trade_allowed is not true.")
            if acct.trade_expert is not True:
                reasons.append("MT5 account trade_expert is not true.")
            if mode != "DEMO":
                reasons.append(f"Account trade_mode is {mode}; only DEMO is permitted.")
        except Mt5Unavailable:
            reasons.append("Connected account cannot be determined (MT5 unavailable).")
        kill = _kill_file().exists()
        if kill:
            reasons.append("Execution kill file is present.")
        return ExecutionStatusResponse(
            enabled=_enabled(),
            token_configured=bool(_token()),
            allowed_accounts=_allowed_accounts(),
            account_login=login,
            server=server,
            trade_mode=mode,
            kill_file_present=kill,
            allowed=not reasons,
            reasons=reasons,
        )

    # ── preparation / validation ─────────────────────────────────────────────

    def _prepare(self, req: OrderRequest) -> tuple[dict[str, Any], dict[str, str], int | None]:
        """Validate and build the MT5 request. Returns (mt5_request, printable_request, tick_time_raw)."""
        if mt5 is None or not self._connection.ensure_connected():
            raise Mt5Unavailable("MT5 terminal unavailable.")
        problems: list[str] = []
        try:
            info = mt5.symbol_info(req.symbol)
            if info is None:
                raise _Invalid([f"Unknown symbol {req.symbol!r}."])
            mt5.symbol_select(req.symbol, True)
            tick = mt5.symbol_info_tick(req.symbol)
        except _Invalid:
            raise
        except Exception as exc:
            raise Mt5Unavailable(f"symbol data failed: {type(exc).__name__}") from exc
        if tick is None or not getattr(tick, "bid", 0) or not getattr(tick, "ask", 0):
            raise _Invalid(["No valid tick (bid/ask) for symbol."])

        digits = getattr(info, "digits", None)
        point = Decimal(str(getattr(info, "point", 0) or 0))
        if not isinstance(digits, int) or point <= 0:
            raise _Invalid(["Symbol digits/point unavailable."])
        bid, ask = mt5_price(tick.bid, digits), mt5_price(tick.ask, digits)
        stops = Decimal(int(getattr(info, "trade_stops_level", getattr(info, "stops_level", 0)) or 0)) * point
        buy = req.side == "BUY"

        tmode = _opt_int(getattr(info, "trade_mode", None))
        if tmode != 4 and not (tmode == 1 and buy) and not (tmode == 2 and not buy):
            problems.append(f"Symbol trade_mode {tmode} does not permit {req.side} opens.")

        vmin = Decimal(str(getattr(info, "volume_min", 0) or 0))
        vmax = Decimal(str(getattr(info, "volume_max", 0) or 0))
        vstep = Decimal(str(getattr(info, "volume_step", 0) or 0))
        if vmin <= 0 or vstep <= 0 or vmax <= 0:
            problems.append("Symbol volume limits unavailable.")
        else:
            if not vmin <= req.volume <= vmax:
                problems.append(f"Volume {req.volume} outside [{vmin}, {vmax}].")
            if ((req.volume - vmin) % vstep) != 0:
                problems.append(f"Volume {req.volume} is not a multiple of step {vstep} from min {vmin}.")

        grid = Decimal(1).scaleb(-digits)
        for name, v in (("sl", req.sl), ("tp", req.tp)):
            if v.quantize(grid, rounding=ROUND_HALF_EVEN) != v:
                problems.append(f"{name} {v} has more than {digits} decimals.")

        entry = ask if buy else bid
        ref = bid if buy else ask  # MT5 measures stop distance from the closing price
        if buy:
            if not req.sl < ref:
                problems.append(f"BUY sl {req.sl} must be below bid {bid}.")
            if not req.tp > ref:
                problems.append(f"BUY tp {req.tp} must be above bid {bid}.")
        else:
            if not req.sl > ref:
                problems.append(f"SELL sl {req.sl} must be above ask {ask}.")
            if not req.tp < ref:
                problems.append(f"SELL tp {req.tp} must be below ask {ask}.")
        if abs(ref - req.sl) < stops:
            problems.append(f"sl {req.sl} is within stops_level ({stops}) of {ref}.")
        if abs(ref - req.tp) < stops:
            problems.append(f"tp {req.tp} is within stops_level ({stops}) of {ref}.")
        if req.expected_price is not None and abs(entry - req.expected_price) > point * req.deviation_points:
            problems.append(f"Market {entry} deviates from expected_price {req.expected_price} by more than "
                            f"{req.deviation_points} points.")

        flags = _opt_int(getattr(info, "filling_mode", None)) or 0
        if flags & 1:
            filling = mt5.ORDER_FILLING_FOK
        elif flags & 2:
            filling = mt5.ORDER_FILLING_IOC
        else:
            filling = None
            problems.append("Symbol supports neither FOK nor IOC filling.")
        if problems:
            raise _Invalid(problems)

        comment = "LFT " + req.client_order_id
        request = {
            "action": mt5.TRADE_ACTION_DEAL,
            "symbol": req.symbol,
            "volume": float(req.volume),
            "type": mt5.ORDER_TYPE_BUY if buy else mt5.ORDER_TYPE_SELL,
            "price": float(entry),
            "sl": float(req.sl),
            "tp": float(req.tp),
            "deviation": req.deviation_points,
            "magic": req.magic,
            "comment": comment,
            "type_time": mt5.ORDER_TIME_GTC,
            "type_filling": filling,
        }
        printable = {
            "action": "DEAL", "symbol": req.symbol, "side": req.side, "volume": str(req.volume),
            "price": str(entry), "sl": str(req.sl), "tp": str(req.tp), "deviation": str(req.deviation_points),
            "magic": str(req.magic), "comment": comment, "type_time": "GTC",
            "type_filling": "FOK" if flags & 1 else "IOC",
        }
        return request, printable, _opt_int(getattr(tick, "time", None))

    # ── order-check ──────────────────────────────────────────────────────────

    def order_check(self, req: OrderRequest, token_header: str | None) -> OrderCheckResponse:
        with _LOCK:
            reasons = self.check_guards(token_header)
            if reasons:
                _try_journal("guard_blocked", req.client_order_id, {"endpoint": "order-check", "reasons": reasons})
                raise ExecutionForbidden(reasons)
            try:
                request, printable, _ = self._prepare(req)
            except _Invalid as exc:
                return OrderCheckResponse(client_order_id=req.client_order_id, ok=False,
                                          comment="; ".join(exc.reasons))
            _try_journal("order_check_request", req.client_order_id, printable)
            try:
                res = mt5.order_check(request)
            except Exception as exc:
                return OrderCheckResponse(client_order_id=req.client_order_id, ok=False,
                                          comment=f"order_check exception: {type(exc).__name__}", request=printable)
            if res is None:
                return OrderCheckResponse(client_order_id=req.client_order_id, ok=False,
                                          comment="order_check returned None", request=printable)
            code = _opt_int(getattr(res, "retcode", None))
            out = OrderCheckResponse(
                client_order_id=req.client_order_id,
                ok=code in (0, RET_DONE),
                retcode=code,
                retcode_name=_rname(code),
                comment=getattr(res, "comment", None),
                margin=dec(getattr(res, "margin", None)),
                margin_free=dec(getattr(res, "margin_free", None)),
                balance=dec(getattr(res, "balance", None)),
                equity=dec(getattr(res, "equity", None)),
                request=printable,
            )
            _try_journal("order_check_response", req.client_order_id, out.model_dump(mode="json"))
            return out

    # ── execute ──────────────────────────────────────────────────────────────

    def execute(self, req: OrderRequest, token_header: str | None) -> ExecutionResult:
        cid = req.client_order_id
        with _LOCK:
            reasons = self.check_guards(token_header)
            if reasons:
                _try_journal("guard_blocked", cid, {"endpoint": "orders", "reasons": reasons})
                raise ExecutionForbidden(reasons)

            # Idempotency: anything already carrying this comment blocks a new send.
            existing = self.lookup(cid)
            if existing.status != "NOT_FOUND":
                dup = existing.model_copy(update={
                    "status": "DUPLICATE",
                    "details": existing.details + [f"client_order_id already used (existing status {existing.status}); nothing sent."],
                })
                _try_journal("duplicate", cid, dup.model_dump(mode="json"))
                return dup

            base = {"client_order_id": cid, "volume_requested": req.volume}
            try:
                request, printable, tick_time = self._prepare(req)
            except _Invalid as exc:
                res = ExecutionResult(**base, status="REJECTED", details=exc.reasons)
                _try_journal("validation_rejected", cid, res.model_dump(mode="json"))
                return res
            base["server_time_raw"] = tick_time

            try:
                chk = mt5.order_check(request)
            except Exception as exc:
                chk, chk_err = None, type(exc).__name__
            else:
                chk_err = "returned None"
            if chk is None:
                res = ExecutionResult(**base, status="REJECTED", details=[f"order_check {chk_err}; order not sent."])
                _try_journal("order_check_failed", cid, res.model_dump(mode="json"))
                return res
            code = _opt_int(getattr(chk, "retcode", None))
            if code not in (0, RET_DONE):
                res = ExecutionResult(
                    **base, status="REJECTED", retcode=code, retcode_name=_rname(code),
                    broker_comment=getattr(chk, "comment", None),
                    details=["order_check failed; order not sent."],
                )
                _try_journal("order_check_failed", cid, res.model_dump(mode="json"))
                return res

            try:
                journal("order_send_request", cid, printable)
            except Exception as exc:
                res = ExecutionResult(**base, status="REJECTED",
                                      details=[f"Execution journal unavailable ({type(exc).__name__}); order not sent."])
                logger.error("Execution journal unavailable; refusing to send.")
                return res

            # Single send, never retried.
            try:
                sent = mt5.order_send(request)
            except Exception as exc:
                res = ExecutionResult(**base, status="UNCERTAIN",
                                      details=[f"order_send raised {type(exc).__name__}; resolve via lookup before any retry."])
                _try_journal("order_send_exception", cid, res.model_dump(mode="json"))
                return res
            if sent is None:
                res = ExecutionResult(**base, status="UNCERTAIN",
                                      details=["order_send returned None; resolve via lookup before any retry."])
                _try_journal("order_send_none", cid, res.model_dump(mode="json"))
                return res

            res = self._classify(req, sent, base)
            if res.status in ("FILLED", "PARTIAL"):
                self._read_back(req, res, Decimal(str(getattr(self._info(req.symbol), "point", 0) or 0)))
            _try_journal("order_send_response", cid, res.model_dump(mode="json"))
            return res

    @staticmethod
    def _info(symbol: str) -> Any:
        try:
            return mt5.symbol_info(symbol)
        except Exception:
            return None

    def _classify(self, req: OrderRequest, sent: Any, base: dict[str, Any]) -> ExecutionResult:
        code = _opt_int(getattr(sent, "retcode", None))
        common = dict(
            retcode=code, retcode_name=_rname(code), broker_comment=getattr(sent, "comment", None),
            order=_opt_int(getattr(sent, "order", None)) or None,
            deal=_opt_int(getattr(sent, "deal", None)) or None,
        )
        digits = getattr(self._info(req.symbol), "digits", None)
        price = dec(getattr(sent, "price", None), digits if isinstance(digits, int) else None)
        if price is not None and price == 0:
            price = None
        if code in (RET_DONE, RET_DONE_PARTIAL):
            filled = dec(getattr(sent, "volume", None))
            if filled is None or filled <= 0:
                return ExecutionResult(**base, **common, price=price, status="UNCERTAIN",
                                       details=["Done retcode but no filled volume reported; resolve via lookup."])
            status = "PARTIAL" if (code == RET_DONE_PARTIAL or filled < req.volume) else "FILLED"
            return ExecutionResult(**base, **common, price=price, volume_filled=filled, status=status,
                                   details=["Partial fill: remaining volume was not filled."] if status == "PARTIAL" else [])
        if code is None or code in AMBIGUOUS_RETCODES:
            return ExecutionResult(**base, **common, price=price, status="UNCERTAIN",
                                   details=["Ambiguous broker result; resolve via lookup before any retry."])
        return ExecutionResult(**base, **common, status="REJECTED", details=["Broker rejected the order."])

    def _read_back(self, req: OrderRequest, res: ExecutionResult, point: Decimal) -> None:
        """Locate the resulting position and verify SL/TP are attached with the requested values."""
        try:
            pos = None
            pid = None
            if res.deal:
                deals = as_list(mt5.history_deals_get(ticket=res.deal), "history_deals_get")
                if deals:
                    pid = _opt_int(getattr(deals[0], "position_id", None))
            if pid:
                found = as_list(mt5.positions_get(ticket=pid), "positions_get")
                pos = found[0] if found else None
            if pos is None:
                for p in as_list(mt5.positions_get(symbol=req.symbol), "positions_get"):
                    if getattr(p, "comment", None) == "LFT " + req.client_order_id:
                        pos = p
                        break
            if pos is None:
                res.position_ticket = pid
                res.details.append("Position not found on read-back; protection NOT verified.")
                return
            res.position_ticket = _opt_int(getattr(pos, "ticket", None))
            digits = getattr(self._info(req.symbol), "digits", None)
            d = digits if isinstance(digits, int) else None
            sl = getattr(pos, "sl", 0) or 0
            tp = getattr(pos, "tp", 0) or 0
            res.sl_on_position = dec(sl, d) if sl else None
            res.tp_on_position = dec(tp, d) if tp else None
            half = point / 2
            ok = (
                res.sl_on_position is not None and res.tp_on_position is not None and point > 0
                and abs(res.sl_on_position - req.sl) <= half and abs(res.tp_on_position - req.tp) <= half
            )
            res.protection_verified = bool(ok)
            if not ok:
                res.details.append("PROTECTION NOT VERIFIED: SL/TP missing or different on the position. Manual action required.")
        except Exception as exc:
            res.protection_verified = False
            res.details.append(f"Read-back failed ({type(exc).__name__}); protection NOT verified.")

    # ── lookup ───────────────────────────────────────────────────────────────

    def lookup(self, client_order_id: str) -> ExecutionResult:
        """Find an order/position by comment 'LFT <id>' (open positions, active orders, 7 days of history).
        Read-only. Raises Mt5Unavailable if the state cannot be read."""
        if mt5 is None or not self._connection.ensure_connected():
            raise Mt5Unavailable("MT5 terminal unavailable.")
        comment = "LFT " + client_order_id
        now = int(time.time())
        lo, hi = now - 8 * 86400, now + 86400  # raw server clock is within UTC+-14h of UTC
        try:
            positions = [p for p in as_list(mt5.positions_get(), "positions_get") if getattr(p, "comment", None) == comment]
            orders = [o for o in as_list(mt5.orders_get(), "orders_get") if getattr(o, "comment", None) == comment]
            deals = [d for d in as_list(mt5.history_deals_get(lo, hi), "history_deals_get")
                     if getattr(d, "comment", None) == comment and _opt_int(getattr(d, "entry", None)) == 0]
            horders = [o for o in as_list(mt5.history_orders_get(lo, hi), "history_orders_get")
                       if getattr(o, "comment", None) == comment]
        except Mt5Unavailable:
            raise
        except Exception as exc:
            raise Mt5Unavailable(f"lookup failed: {type(exc).__name__}") from exc

        base: dict[str, Any] = {"client_order_id": client_order_id}
        requested = None
        if horders:
            requested = dec(getattr(horders[0], "volume_initial", None))
            base["order"] = _opt_int(getattr(horders[0], "ticket", None))
            base["volume_requested"] = requested
        if positions or deals:
            filled = sum((dec(getattr(d, "volume", 0)) or Decimal(0) for d in deals), Decimal(0))
            pos = positions[0] if positions else None
            if filled == 0 and pos is not None:
                filled = dec(getattr(pos, "volume", None)) or Decimal(0)
            details = ["Found by comment lookup."]
            status = "FILLED"
            if requested is not None and filled < requested:
                status = "PARTIAL"
            out = ExecutionResult(**base, status=status, volume_filled=filled, details=details)
            if deals:
                out.deal = _opt_int(getattr(deals[0], "ticket", None))
                out.order = out.order or _opt_int(getattr(deals[0], "order", None))
                out.price = dec(getattr(deals[0], "price", None))
                out.position_ticket = _opt_int(getattr(deals[0], "position_id", None))
                out.server_time_raw = _opt_int(getattr(deals[0], "time", None))
            if pos is not None:
                out.position_ticket = _opt_int(getattr(pos, "ticket", None))
                sl, tp = getattr(pos, "sl", 0) or 0, getattr(pos, "tp", 0) or 0
                symbol = getattr(pos, "symbol", None)
                info = self._info(symbol) if symbol else None
                digits = getattr(info, "digits", None)
                point = Decimal(str(getattr(info, "point", 0) or 0)) if info is not None else Decimal(0)
                out.sl_on_position = dec(sl, digits if isinstance(digits, int) else None) if sl else None
                out.tp_on_position = dec(tp, digits if isinstance(digits, int) else None) if tp else None

                # A lookup is allowed to confirm protection only when the broker's historical
                # order retains the originally requested SL/TP and the live position matches
                # both values within half a point. Presence alone is not proof of protection.
                historical = horders[0] if horders else None
                requested_sl = dec(getattr(historical, "sl", None), digits if isinstance(digits, int) else None) if historical else None
                requested_tp = dec(getattr(historical, "tp", None), digits if isinstance(digits, int) else None) if historical else None
                half_point = point / 2
                verified = (
                    point > 0 and out.sl_on_position is not None and out.tp_on_position is not None
                    and requested_sl is not None and requested_sl > 0
                    and requested_tp is not None and requested_tp > 0
                    and abs(out.sl_on_position - requested_sl) <= half_point
                    and abs(out.tp_on_position - requested_tp) <= half_point
                )
                out.protection_verified = bool(verified)
                if verified:
                    out.details.append("SL/TP values verified against the broker's historical order within half a point.")
                else:
                    out.details.append("PROTECTION NOT VERIFIED: position SL/TP could not be matched to the broker's historical order.")
            else:
                out.details.append("Position no longer open; protection not verifiable.")
            return out
        if orders:
            return ExecutionResult(**base, status="UNCERTAIN", details=["Order is still active at the broker."])
        if horders:
            state = _opt_int(getattr(horders[0], "state", None))
            return ExecutionResult(**base, status="REJECTED",
                                   details=[f"Order found in history without deals (state {state})."])
        return ExecutionResult(client_order_id=client_order_id, status="NOT_FOUND",
                               details=["No position, order or deal carries this client_order_id (7 days)."])
