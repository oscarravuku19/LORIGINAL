"""
Broker account, symbol specification, open positions and deal history. READ-ONLY.

Only account_info, symbol_info(+symbol_select), symbol_info_tick, positions_get and
history_deals_get are used. History windows use INTEGER raw server seconds only (never datetimes).
"""
from __future__ import annotations

import logging
from decimal import Decimal
from typing import Any

from app.models.account import AccountResponse, DealResponse, PositionResponse, SymbolSpecResponse
from app.mt5.connection import Mt5ConnectionManager
from app.mt5.server_time import MIN_RAW
from app.services.candle_service import mt5_price

logger = logging.getLogger(__name__)

try:
    import MetaTrader5 as mt5
except ImportError:  # pragma: no cover
    mt5 = None  # type: ignore[assignment]


class Mt5Unavailable(RuntimeError):
    """MT5 package/terminal not available or a call failed."""


class UnknownSymbol(LookupError):
    pass


ACCOUNT_TRADE_MODE = {0: "DEMO", 1: "CONTEST", 2: "REAL"}
SYMBOL_TRADE_MODE = {0: "DISABLED", 1: "LONGONLY", 2: "SHORTONLY", 3: "CLOSEONLY", 4: "FULL"}
POSITION_TYPE = {0: "BUY", 1: "SELL"}
DEAL_TYPE = {
    0: "BUY", 1: "SELL", 2: "BALANCE", 3: "CREDIT", 4: "CHARGE", 5: "CORRECTION", 6: "BONUS",
    7: "COMMISSION", 8: "COMMISSION_DAILY", 9: "COMMISSION_MONTHLY", 10: "COMMISSION_AGENT_DAILY",
    11: "COMMISSION_AGENT_MONTHLY", 12: "INTEREST", 13: "BUY_CANCELED", 14: "SELL_CANCELED",
    15: "DIVIDEND", 16: "DIVIDEND_FRANKED", 17: "TAX",
}
DEAL_ENTRY = {0: "IN", 1: "OUT", 2: "INOUT", 3: "OUT_BY"}


# ── helpers ───────────────────────────────────────────────────────────────────

def dec(value: Any, digits: int | None = None) -> Decimal | None:
    """Decimal from an MT5 number; None if missing. With digits: quantised price."""
    if value is None:
        return None
    try:
        if isinstance(value, bool):
            return None
        if isinstance(value, int):
            return Decimal(value)
        f = float(value)
        if f != f or f in (float("inf"), float("-inf")):
            return None
        return mt5_price(f, digits) if digits is not None else Decimal(str(f))
    except Exception:
        return None


def price_or_none(value: Any, digits: int | None) -> Decimal | None:
    """Price where 0 means 'not set' (sl/tp)."""
    if value is None:
        return None
    try:
        if float(value) == 0:
            return None
    except Exception:
        return None
    return dec(value, digits)


def _int(value: Any) -> int | None:
    try:
        return None if value is None else int(value)
    except Exception:
        return None


def _str(value: Any) -> str | None:
    return None if value is None else str(value)


def _bool(value: Any) -> bool | None:
    return None if value is None else bool(value)


def last_error_ok() -> bool:
    """True when MT5's last_error is RES_S_OK (1) (MT5 returns None + OK for 'no rows')."""
    try:
        err = mt5.last_error()
        return bool(err) and int(err[0]) == 1
    except Exception:
        return False


def as_list(result: Any, what: str) -> list:
    """Normalise an MT5 sequence result. None with an OK last_error means empty; otherwise error."""
    if result is None:
        if last_error_ok():
            return []
        raise Mt5Unavailable(f"MT5 {what} failed: {_safe_last_error()}")
    return list(result)


def _safe_last_error() -> Any:
    try:
        return mt5.last_error()
    except Exception:
        return None


class AccountService:
    def __init__(self, connection: Mt5ConnectionManager) -> None:
        self._connection = connection

    def _require(self) -> None:
        if mt5 is None or not self._connection.ensure_connected():
            raise Mt5Unavailable("MT5 terminal unavailable.")

    # ── account ──────────────────────────────────────────────────────────────
    def get_account(self) -> AccountResponse:
        self._require()
        try:
            a = mt5.account_info()
        except Exception as exc:
            raise Mt5Unavailable(f"account_info failed: {type(exc).__name__}") from exc
        if a is None:
            raise Mt5Unavailable("account_info returned None.")
        return AccountResponse(
            login=_int(getattr(a, "login", None)),
            server=_str(getattr(a, "server", None)),
            company=_str(getattr(a, "company", None)),
            currency=_str(getattr(a, "currency", None)),
            balance=dec(getattr(a, "balance", None)),
            equity=dec(getattr(a, "equity", None)),
            margin=dec(getattr(a, "margin", None)),
            margin_free=dec(getattr(a, "margin_free", None)),
            margin_level=dec(getattr(a, "margin_level", None)),
            leverage=_int(getattr(a, "leverage", None)),
            trade_mode=ACCOUNT_TRADE_MODE.get(_int(getattr(a, "trade_mode", None))),
            trade_allowed=_bool(getattr(a, "trade_allowed", None)),
            trade_expert=_bool(getattr(a, "trade_expert", None)),
        )

    # ── symbol spec ──────────────────────────────────────────────────────────
    def get_symbol_spec(self, symbol: str) -> SymbolSpecResponse:
        self._require()
        try:
            info = mt5.symbol_info(symbol)
            if info is None:
                raise UnknownSymbol(symbol)
            try:
                mt5.symbol_select(symbol, True)
            except Exception as exc:
                logger.warning("symbol_select('%s') exception: %s", symbol, type(exc).__name__)
            info = mt5.symbol_info(symbol) or info
            tick = mt5.symbol_info_tick(symbol)
        except UnknownSymbol:
            raise
        except Exception as exc:
            raise Mt5Unavailable(f"symbol_info failed: {type(exc).__name__}") from exc

        g = lambda name: getattr(info, name, None)  # noqa: E731
        digits = g("digits")
        digits = int(digits) if isinstance(digits, int) and 0 <= digits <= 10 else None
        fm = _int(g("filling_mode"))
        filling = None
        if fm is not None:
            parts = [n for bit, n in ((1, "FOK"), (2, "IOC")) if fm & bit]
            filling = "|".join(parts) if parts else "NONE"
        bid = getattr(tick, "bid", None) if tick is not None else None
        ask = getattr(tick, "ask", None) if tick is not None else None
        msc = _int(getattr(tick, "time_msc", None)) if tick is not None else None
        return SymbolSpecResponse(
            symbol=symbol,
            digits=digits,
            point=dec(g("point")),
            trade_tick_size=dec(g("trade_tick_size")),
            trade_tick_value=dec(g("trade_tick_value")),
            trade_tick_value_profit=dec(g("trade_tick_value_profit")),
            trade_tick_value_loss=dec(g("trade_tick_value_loss")),
            trade_contract_size=dec(g("trade_contract_size")),
            volume_min=dec(g("volume_min")),
            volume_max=dec(g("volume_max")),
            volume_step=dec(g("volume_step")),
            currency_base=_str(g("currency_base")),
            currency_profit=_str(g("currency_profit")),
            currency_margin=_str(g("currency_margin")),
            stops_level=_int(g("trade_stops_level") if g("trade_stops_level") is not None else g("stops_level")),
            freeze_level=_int(g("trade_freeze_level") if g("trade_freeze_level") is not None else g("freeze_level")),
            spread_points=_int(g("spread")),
            trade_mode=SYMBOL_TRADE_MODE.get(_int(g("trade_mode"))),
            filling_mode=filling,
            filling_mode_flags=fm,
            bid=dec(bid, digits) if bid is not None and tick is not None else None,
            ask=dec(ask, digits) if ask is not None and tick is not None else None,
            tick_time_msc=msc if msc else None,
        )

    # ── positions ────────────────────────────────────────────────────────────
    def get_positions(self) -> list[PositionResponse]:
        self._require()
        try:
            rows = as_list(mt5.positions_get(), "positions_get")
        except Mt5Unavailable:
            raise
        except Exception as exc:
            raise Mt5Unavailable(f"positions_get failed: {type(exc).__name__}") from exc
        digits_cache: dict[str, int | None] = {}
        return [position_to_model(p, digits_cache) for p in rows]

    # ── deals ────────────────────────────────────────────────────────────────
    def get_deals(self, server_from: int, server_to: int) -> list[DealResponse]:
        """Deals with server_from <= time_raw < server_to (half-open, raw seconds)."""
        if server_from < MIN_RAW:
            raise ValueError(f"server_from {server_from} is before {MIN_RAW} (2000-01-01).")
        if server_to <= server_from:
            raise ValueError("server_to must be greater than server_from (half-open window).")
        self._require()
        try:
            # MT5 treats both bounds as inclusive; pass server_to - 1 for the half-open contract.
            rows = as_list(mt5.history_deals_get(int(server_from), int(server_to) - 1), "history_deals_get")
        except Mt5Unavailable:
            raise
        except Exception as exc:
            raise Mt5Unavailable(f"history_deals_get failed: {type(exc).__name__}") from exc
        digits_cache: dict[str, int | None] = {}
        out = [deal_to_model(d, digits_cache) for d in rows]
        out = [d for d in out if d.time_raw is None or server_from <= d.time_raw < server_to]
        out.sort(key=lambda d: (d.time_msc or 0, d.ticket))
        return out


def _digits(symbol: str | None, cache: dict[str, int | None]) -> int | None:
    if not symbol:
        return None
    if symbol not in cache:
        try:
            info = mt5.symbol_info(symbol)
            d = getattr(info, "digits", None) if info is not None else None
            cache[symbol] = int(d) if isinstance(d, int) and 0 <= d <= 10 else None
        except Exception:
            cache[symbol] = None
    return cache[symbol]


def position_to_model(p: Any, cache: dict[str, int | None]) -> PositionResponse:
    sym = _str(getattr(p, "symbol", None))
    d = _digits(sym, cache)
    return PositionResponse(
        ticket=int(p.ticket),
        identifier=_int(getattr(p, "identifier", None)),
        symbol=sym,
        type=POSITION_TYPE.get(_int(getattr(p, "type", None))),
        volume=dec(getattr(p, "volume", None)),
        price_open=dec(getattr(p, "price_open", None), d),
        sl=price_or_none(getattr(p, "sl", None), d),
        tp=price_or_none(getattr(p, "tp", None), d),
        price_current=dec(getattr(p, "price_current", None), d),
        profit=dec(getattr(p, "profit", None)),
        swap=dec(getattr(p, "swap", None)),
        time_raw=_int(getattr(p, "time", None)),
        time_msc=_int(getattr(p, "time_msc", None)),
        magic=_int(getattr(p, "magic", None)),
        comment=_str(getattr(p, "comment", None)),
    )


def deal_to_model(x: Any, cache: dict[str, int | None]) -> DealResponse:
    sym = _str(getattr(x, "symbol", None)) or None
    d = _digits(sym, cache)
    return DealResponse(
        ticket=int(x.ticket),
        order=_int(getattr(x, "order", None)),
        position_id=_int(getattr(x, "position_id", None)),
        symbol=sym,
        type=DEAL_TYPE.get(_int(getattr(x, "type", None))),
        entry=DEAL_ENTRY.get(_int(getattr(x, "entry", None))),
        volume=dec(getattr(x, "volume", None)),
        price=dec(getattr(x, "price", None), d),
        profit=dec(getattr(x, "profit", None)),
        commission=dec(getattr(x, "commission", None)),
        swap=dec(getattr(x, "swap", None)),
        fee=dec(getattr(x, "fee", None)),
        time_raw=_int(getattr(x, "time", None)),
        time_msc=_int(getattr(x, "time_msc", None)),
        magic=_int(getattr(x, "magic", None)),
        comment=_str(getattr(x, "comment", None)),
    )
