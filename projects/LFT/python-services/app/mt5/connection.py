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
            if not mt5.symbol_select(symbol, True):
                raise RuntimeError("MT5 could not select the requested symbol.")
            rates = mt5.copy_rates_range(symbol, tf, server_from, server_to - 1)
        except ValueError:
            raise
        except Exception as exc:
            raise RuntimeError(f"Raw historical-rate query failed: {type(exc).__name__}") from exc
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
            "symbol": symbol,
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
