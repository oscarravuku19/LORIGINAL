"""
MT5 connection manager.

IMPORTANT: This module is READ-ONLY. No order_send or execution functions
are permitted. Any call to order_send, order_check, positions_modify,
or equivalent MT5 execution functions must NOT be added here.

The module handles connection lifecycle only. If MT5 is not installed or
the terminal is not running, all operations fail gracefully without
crashing the service.
"""
from __future__ import annotations

import logging
from dataclasses import dataclass
from typing import Any

logger = logging.getLogger(__name__)

# MT5 may not be installed in every deployment environment.
# Import is wrapped so the service starts even without it.
try:
    import MetaTrader5 as mt5
    MT5_AVAILABLE = True
except ImportError:
    mt5 = None  # type: ignore[assignment]
    MT5_AVAILABLE = False
    logger.warning(
        "MetaTrader5 package not installed. MT5 features will be unavailable. "
        "Install with: pip install MetaTrader5"
    )


@dataclass
class Mt5ConnectionStatus:
    connected: bool
    message: str
    server: str | None = None
    account_login: int | None = None


class Mt5ConnectionManager:
    """
    Manages a single MT5 terminal connection.

    Credentials are accepted from settings but NEVER logged or returned
    via the API. If no credentials are provided, the manager uses the
    terminal that is already open and logged in.
    """

    def __init__(
        self,
        login: int | None = None,
        password: str | None = None,
        server: str | None = None,
    ) -> None:
        self._login = login
        self._password = password  # never logged
        self._server = server
        self._initialized = False

    # ── Connection lifecycle ──────────────────────────────────────────────────

    def initialize(self) -> bool:
        """
        Attempt to connect to the MT5 terminal.
        Returns True on success, False on failure.
        Never raises — callers receive False and log the reason.
        """
        if not MT5_AVAILABLE:
            logger.warning("MT5 package unavailable — cannot initialise.")
            return False

        try:
            kwargs: dict[str, Any] = {}
            if self._login:
                kwargs["login"] = self._login
            if self._server:
                kwargs["server"] = self._server
            # password intentionally not logged
            if self._password:
                kwargs["password"] = self._password

            result = mt5.initialize(**kwargs) if kwargs else mt5.initialize()
            if result:
                self._initialized = True
                logger.info("MT5 initialized successfully.")
            else:
                error = mt5.last_error()
                logger.error("MT5 initialization failed: %s", error)
            return result
        except Exception as exc:
            logger.error("MT5 initialization exception: %s", exc)
            return False

    def shutdown(self) -> None:
        if MT5_AVAILABLE and self._initialized:
            try:
                mt5.shutdown()
                self._initialized = False
                logger.info("MT5 connection closed.")
            except Exception as exc:
                logger.warning("MT5 shutdown exception: %s", exc)

    def ensure_connected(self) -> bool:
        """Check connection and attempt re-init if disconnected."""
        if not MT5_AVAILABLE:
            return False
        if not self._initialized:
            return self.initialize()
        try:
            info = mt5.terminal_info()
            if info is None:
                logger.warning("MT5 terminal_info returned None — reconnecting.")
                self._initialized = False
                return self.initialize()
            return True
        except Exception as exc:
            logger.warning("MT5 connection check failed: %s", exc)
            self._initialized = False
            return self.initialize()

    def resolve_symbol(self, requested_symbol: str) -> str:
        """Resolve a canonical symbol to one unambiguous symbol in the connected broker terminal."""
        if not MT5_AVAILABLE or not self._initialized:
            raise RuntimeError("Existing MT5 connection is not initialized.")
        requested = requested_symbol.strip()
        if not requested or len(requested) > 32:
            raise ValueError("Invalid symbol.")
        # Lightweight test doubles and restricted deployments may expose only the
        # MT5 calls needed by their test/diagnostic path. The real MetaTrader5
        # package provides both discovery methods; without them, preserve the
        # requested symbol rather than failing before the underlying operation.
        symbol_info = getattr(mt5, "symbol_info", None)
        symbols_get = getattr(mt5, "symbols_get", None)
        if not callable(symbol_info) or not callable(symbols_get):
            return requested
        exact = symbol_info(requested)
        if exact is not None:
            return requested
        available = symbols_get()
        if available is None:
            raise RuntimeError(f"MT5 could not enumerate symbols (last_error={mt5.last_error()!r}).")
        prefix = requested.casefold()
        candidates = []
        for item in available:
            name = str(getattr(item, "name", ""))
            suffix = name[len(requested):] if name.casefold().startswith(prefix) else ""
            if not suffix or len(suffix) > 5:
                continue
            # Do not confuse a six-letter FX pair with a longer currency cross
            # (EURUSDJPY must never be treated as EURUSD + broker suffix).
            if len(requested) == 6 and suffix.isalpha() and len(suffix) == 3:
                continue
            candidates.append(name)
        if len(candidates) == 1:
            return candidates[0]
        if not candidates:
            raise RuntimeError(f"MT5 symbol {requested!r} was not found; no broker alias matched.")
        raise RuntimeError(
            f"MT5 symbol {requested!r} is ambiguous; matching broker symbols: {sorted(candidates)}."
        )

    # ── Status ────────────────────────────────────────────────────────────────


    def get_diagnostics(self) -> dict[str, Any]:
        """
        Read raw account/terminal metadata from the existing connection.

        Unlike get_status(), this method never initializes or reconnects MT5.
        It is diagnostic-only and must remain free of order/execution calls.
        """
        if not MT5_AVAILABLE or not self._initialized:
            raise RuntimeError("Existing MT5 connection is not initialized.")

        try:
            account_info = mt5.account_info()
            terminal_info = mt5.terminal_info()
        except Exception as exc:
            raise RuntimeError(f"MT5 diagnostics failed: {type(exc).__name__}") from exc

        if account_info is None or terminal_info is None:
            raise RuntimeError("MT5 account or terminal metadata is unavailable.")

        raw_trade_mode = getattr(account_info, "trade_mode", None)
        try:
            raw_trade_mode = int(raw_trade_mode) if raw_trade_mode is not None else None
        except (TypeError, ValueError):
            raw_trade_mode = None

        trade_modes = {0: "DEMO", 1: "CONTEST", 2: "REAL"}
        return {
            "connected": bool(getattr(terminal_info, "connected", False)),
            "server": getattr(account_info, "server", None),
            "company": getattr(account_info, "company", None),
            "trade_mode_raw": raw_trade_mode,
            "trade_mode_label": trade_modes.get(raw_trade_mode),
            "terminal_name": getattr(terminal_info, "name", None),
            "terminal_company": getattr(terminal_info, "company", None),
            "terminal_tradeapi_disabled": getattr(terminal_info, "tradeapi_disabled", None),
            "terminal_trade_allowed": getattr(account_info, "trade_allowed", None),
            "terminal_trade_expert": getattr(account_info, "trade_expert", None),
        }

    def get_server_time_diagnostics(self, symbol: str) -> dict[str, Any]:
        """
        Compare a fresh MT5 tick's broker-wall timestamp with this host's UTC clock.
        The rounded-hour offset is diagnostic evidence only; it is NOT a timezone rule.
        This method never initializes/reconnects MT5 and never executes trades.
        """
        from datetime import datetime, timezone

        if not MT5_AVAILABLE or not self._initialized:
            raise RuntimeError("Existing MT5 connection is not initialized.")
        if not symbol or len(symbol) > 32:
            raise ValueError("Invalid symbol.")

        try:
            broker_symbol = self.resolve_symbol(symbol)
            if not mt5.symbol_select(broker_symbol, True):
                raise RuntimeError(f"MT5 could not select symbol {broker_symbol!r}.")
            tick = mt5.symbol_info_tick(broker_symbol)
        except ValueError:
            raise
        except RuntimeError:
            raise
        except Exception as exc:
            raise RuntimeError(f"MT5 server-time diagnostic failed: {type(exc).__name__}") from exc

        if tick is None:
            raise RuntimeError(f"No current MT5 tick is available for {broker_symbol!r}.")
        raw_ms = getattr(tick, "time_msc", None)
        if raw_ms is None:
            raw_seconds = getattr(tick, "time", None)
            if raw_seconds is None:
                raise RuntimeError("MT5 tick has neither time_msc nor time.")
            raw_ms = int(raw_seconds) * 1000
        raw_ms = int(raw_ms)
        if raw_ms <= 0:
            raise RuntimeError("MT5 returned an invalid tick timestamp.")

        observed_utc = datetime.now(timezone.utc)
        utc_ms = int(observed_utc.timestamp() * 1000)
        raw_minus_utc_ms = raw_ms - utc_ms
        hour_ms = 3_600_000
        offset_candidate_ms = round(raw_minus_utc_ms / hour_ms) * hour_ms
        residual_ms = raw_minus_utc_ms - offset_candidate_ms
        return {
            "read_only": True,
            "server": getattr(mt5.account_info(), "server", None),
            "requested_symbol": symbol,
            "broker_symbol": broker_symbol,
            "observed_utc": observed_utc.isoformat(),
            "tick_server_time_raw": raw_ms // 1000,
            "tick_server_time_raw_msc": raw_ms,
            "raw_minus_utc_seconds": round(raw_minus_utc_ms / 1000, 3),
            "nearest_hour_offset_candidate_seconds": offset_candidate_ms // 1000,
            "residual_after_candidate_seconds": round(residual_ms / 1000, 3),
            "estimated_tick_age_seconds": round(-residual_ms / 1000, 3),
            "candidate_is_plausible": abs(residual_ms) <= 120_000,
            "warning": "Current-time observation only; not proof of historical DST rules or an approved conversion rule.",
        }

    def get_historical_rates_diagnostics(
        self, symbol: str, timeframe: str, server_from: int, server_to: int,
    ) -> dict[str, Any]:
        """
        Read-only summary of raw MT5 historical rates for a half-open server-time window.
        Does not initialize/reconnect MT5 and never returns order or account secrets.
        """
        if not MT5_AVAILABLE or not self._initialized:
            raise RuntimeError("Existing MT5 connection is not initialized.")
        if not symbol or len(symbol) > 32:
            raise ValueError("Invalid symbol.")
        if server_from < 946684800 or server_to <= server_from:
            raise ValueError("Use a valid half-open raw server-time window.")
        if server_to - server_from > 366 * 86400:
            raise ValueError("Diagnostic window is limited to 366 days.")
        from app.mt5.timeframes import get_mt5_timeframe
        try:
            tf = get_mt5_timeframe(timeframe)
            broker_symbol = self.resolve_symbol(symbol)
            if not mt5.symbol_select(broker_symbol, True):
                error = mt5.last_error()
                raise RuntimeError(
                    f"MT5 could not select symbol {broker_symbol!r} (last_error={error!r})."
                )
            rates = mt5.copy_rates_range(broker_symbol, tf, server_from, server_to - 1)
        except ValueError:
            raise
        except RuntimeError:
            raise
        except Exception as exc:
            try:
                error = mt5.last_error()
            except Exception:
                error = "unavailable"
            raise RuntimeError(
                f"Raw historical-rate query failed: {type(exc).__name__}: {exc}; "
                f"last_error={error!r}"
            ) from exc
        if rates is None:
            error = mt5.last_error()
            raise RuntimeError(f"MT5 returned no rates array (last_error={error!r}).")
        names = tuple(getattr(getattr(rates, "dtype", None), "names", None) or ())
        rows = list(rates)
        spread_present = "spread" in names
        tick_volume_present = "tick_volume" in names
        spreads = [int(row["spread"]) for row in rows] if spread_present else []
        volumes = [int(row["tick_volume"]) for row in rows] if tick_volume_present else []
        return {
            "source": "MT5.copy_rates_range",
            "read_only": True,
            "symbol": broker_symbol,
            "requested_symbol": symbol,
            "timeframe": timeframe.upper(),
            "server_from": server_from,
            "server_to_exclusive": server_to,
            "raw_record_count": len(rows),
            "fields": list(names),
            "spread_field_present": spread_present,
            "spread_zero_count": sum(value == 0 for value in spreads),
            "spread_missing_or_negative_count": sum(value < 0 for value in spreads) if spread_present else len(rows),
            "tick_volume_field_present": tick_volume_present,
            "tick_volume_zero_count": sum(value == 0 for value in volumes),
            "first_server_time_raw": int(rows[0]["time"]) if rows else None,
            "last_server_time_raw": int(rows[-1]["time"]) if rows else None,
        }

    def get_historical_ticks_diagnostics(
        self, symbol: str, server_from: int, server_to: int,
    ) -> dict[str, Any]:
        """
        Summarize raw MT5 bid/ask ticks in [server_from, server_to).
        MT5's copy_ticks_range requires UTC datetime arguments; these are created
        from the supplied raw epoch values without applying a local-time shift.
        Read-only, bounded to seven days, and never initializes or reconnects MT5.
        """
        from datetime import datetime, timezone
        from decimal import Decimal, InvalidOperation, ROUND_HALF_UP
        import math

        if not MT5_AVAILABLE or not self._initialized:
            raise RuntimeError("Existing MT5 connection is not initialized.")
        if not symbol or len(symbol) > 32:
            raise ValueError("Invalid symbol.")
        if server_from < 946684800 or server_to <= server_from:
            raise ValueError("Use a valid half-open raw server-time window.")
        if server_to - server_from > 7 * 86400:
            raise ValueError("Historical tick diagnostic window is limited to 7 days.")

        try:
            if not mt5.symbol_select(symbol, True):
                raise RuntimeError("MT5 could not select the requested symbol.")
            info = mt5.symbol_info(symbol)
            if info is None:
                raise RuntimeError("MT5 symbol metadata is unavailable.")
            point = Decimal(str(getattr(info, "point", 0)))
            digits = getattr(info, "digits", None)
            if not point.is_finite() or point <= 0:
                raise RuntimeError("MT5 symbol point size is unavailable or invalid.")
            start_dt = datetime.fromtimestamp(server_from, tz=timezone.utc)
            end_dt = datetime.fromtimestamp(server_to, tz=timezone.utc)
            ticks = mt5.copy_ticks_range(symbol, start_dt, end_dt, mt5.COPY_TICKS_ALL)
        except ValueError:
            raise
        except RuntimeError:
            raise
        except Exception as exc:
            raise RuntimeError(f"Historical tick query failed: {type(exc).__name__}") from exc

        if ticks is None:
            error = mt5.last_error()
            raise RuntimeError(f"MT5 returned no ticks array (last_error={error!r}).")

        names = tuple(getattr(getattr(ticks, "dtype", None), "names", None) or ())
        required = {"time", "bid", "ask"}
        if not required.issubset(names):
            raise RuntimeError("MT5 tick data is missing one or more required fields: time, bid, ask.")

        raw_count = len(ticks)
        missing_quotes = 0
        crossed_quotes = 0
        zero_spreads = 0
        spreads: list[int] = []
        times: list[int] = []
        start_ms, end_ms = server_from * 1000, server_to * 1000

        for tick in ticks:
            raw_seconds = int(tick["time"])
            raw_ms = int(tick["time_msc"]) if "time_msc" in names else raw_seconds * 1000
            if raw_ms < start_ms or raw_ms >= end_ms:
                continue
            times.append(raw_ms)
            try:
                bid = Decimal(str(float(tick["bid"])))
                ask = Decimal(str(float(tick["ask"])))
            except (TypeError, ValueError, InvalidOperation):
                missing_quotes += 1
                continue
            if not bid.is_finite() or not ask.is_finite() or bid <= 0 or ask <= 0:
                missing_quotes += 1
                continue
            if ask < bid:
                crossed_quotes += 1
                continue
            spread_points = int(((ask - bid) / point).quantize(Decimal("1"), rounding=ROUND_HALF_UP))
            if spread_points == 0:
                zero_spreads += 1
            spreads.append(spread_points)

        spreads.sort()

        def percentile(values: list[int], p: float) -> float | None:
            if not values:
                return None
            rank = max(1, math.ceil(p * len(values)))
            return float(values[rank - 1])

        def median(values: list[int]) -> float | None:
            if not values:
                return None
            middle = len(values) // 2
            if len(values) % 2:
                return float(values[middle])
            return (values[middle - 1] + values[middle]) / 2.0

        return {
            "source": "MT5.copy_ticks_range",
            "read_only": True,
            "symbol": symbol,
            "server_from": server_from,
            "server_to_exclusive": server_to,
            "window_seconds": server_to - server_from,
            "raw_record_count": raw_count,
            "in_window_tick_count": len(times),
            "valid_quote_count": len(spreads),
            "missing_or_nonpositive_quote_count": missing_quotes,
            "crossed_quote_count": crossed_quotes,
            "zero_spread_count": zero_spreads,
            "positive_spread_count": sum(value > 0 for value in spreads),
            "spread_unit": "MT5 points",
            "point_size": str(point),
            "digits": int(digits) if isinstance(digits, int) else None,
            "spread_min": min(spreads) if spreads else None,
            "spread_median": median(spreads),
            "spread_average": round(sum(spreads) / len(spreads), 3) if spreads else None,
            "spread_p95": percentile(spreads, 0.95),
            "spread_max": max(spreads) if spreads else None,
            "first_tick_time_msc": min(times) if times else None,
            "last_tick_time_msc": max(times) if times else None,
        }

    def get_historical_ticks_for_spread_import(
        self, symbol: str, server_from: int, server_to: int,
    ) -> dict[str, Any]:
        """
        Return normalized historical bid/ask quote ticks for bounded spread aggregation.
        Read-only; uses only the already-initialized terminal connection.
        """
        from datetime import datetime, timezone
        from decimal import Decimal, ROUND_HALF_UP

        if not MT5_AVAILABLE or not self._initialized:
            raise RuntimeError("Existing MT5 connection is not initialized.")
        if not symbol or len(symbol) > 32:
            raise ValueError("Invalid symbol.")
        if server_from < 946684800 or server_to <= server_from:
            raise ValueError("Use a valid half-open raw server-time window.")
        if server_to - server_from > 7 * 86400:
            raise ValueError("Historical tick import window is limited to 7 days.")

        try:
            if not mt5.symbol_select(symbol, True):
                raise RuntimeError("MT5 could not select the requested symbol.")
            info = mt5.symbol_info(symbol)
            if info is None:
                raise RuntimeError("MT5 symbol metadata is unavailable.")
            point = Decimal(str(getattr(info, "point", 0)))
            digits = getattr(info, "digits", None)
            if not point.is_finite() or point <= 0:
                raise RuntimeError("MT5 symbol point size is unavailable or invalid.")
            ticks = mt5.copy_ticks_range(
                symbol,
                datetime.fromtimestamp(server_from, tz=timezone.utc),
                datetime.fromtimestamp(server_to, tz=timezone.utc),
                mt5.COPY_TICKS_ALL,
            )
        except ValueError:
            raise
        except RuntimeError:
            raise
        except Exception as exc:
            raise RuntimeError(f"Historical tick import query failed: {type(exc).__name__}") from exc

        if ticks is None:
            raise RuntimeError(f"MT5 returned no ticks array (last_error={mt5.last_error()!r}).")
        names = tuple(getattr(getattr(ticks, "dtype", None), "names", None) or ())
        if not {"time", "bid", "ask"}.issubset(names):
            raise RuntimeError("MT5 tick data is missing required fields: time, bid, ask.")

        start_ms, end_ms = server_from * 1000, server_to * 1000
        normalized: list[tuple[int, int]] = []
        missing_quotes = 0
        crossed_quotes = 0
        zero_spreads = 0
        for tick in ticks:
            raw_seconds = int(tick["time"])
            raw_ms = int(tick["time_msc"]) if "time_msc" in names else raw_seconds * 1000
            if raw_ms < start_ms or raw_ms >= end_ms:
                continue
            try:
                bid = Decimal(str(float(tick["bid"])))
                ask = Decimal(str(float(tick["ask"])))
            except Exception:
                missing_quotes += 1
                continue
            if not bid.is_finite() or not ask.is_finite() or bid <= 0 or ask <= 0:
                missing_quotes += 1
                continue
            if ask < bid:
                crossed_quotes += 1
                continue
            spread = int(((ask - bid) / point).quantize(Decimal("1"), rounding=ROUND_HALF_UP))
            if spread == 0:
                zero_spreads += 1
            normalized.append((raw_ms, spread))

        normalized.sort(key=lambda row: row[0])
        return {
            "symbol": symbol,
            "server_from": server_from,
            "server_to_exclusive": server_to,
            "point_size": str(point),
            "digits": int(digits) if isinstance(digits, int) else None,
            "raw_record_count": len(ticks),
            "in_window_tick_count": sum(1 for tick in ticks
                if start_ms <= (int(tick["time_msc"]) if "time_msc" in names else int(tick["time"]) * 1000) < end_ms),
            "valid_quote_count": len(normalized),
            "missing_or_nonpositive_quote_count": missing_quotes,
            "crossed_quote_count": crossed_quotes,
            "zero_spread_count": zero_spreads,
            "ticks": normalized,
        }

    def get_status(self) -> Mt5ConnectionStatus:
        if not MT5_AVAILABLE:
            return Mt5ConnectionStatus(
                connected=False,
                message="MetaTrader5 package not installed.",
            )

        if not self._initialized:
            if not self.initialize():
                return Mt5ConnectionStatus(
                    connected=False,
                    message="MT5 terminal not running or not logged in.",
                )

        try:
            account_info = mt5.account_info()
            terminal_info = mt5.terminal_info()
            if account_info is None or terminal_info is None:
                return Mt5ConnectionStatus(
                    connected=False,
                    message="MT5 connected but account or terminal info unavailable.",
                )
            return Mt5ConnectionStatus(
                connected=True,
                message="Connected.",
                server=account_info.server,
                account_login=account_info.login,
            )
        except Exception as exc:
            logger.error("MT5 status check error: %s", exc)
            return Mt5ConnectionStatus(
                connected=False,
                message=f"Status check error: {type(exc).__name__}",
            )
