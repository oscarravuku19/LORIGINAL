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
