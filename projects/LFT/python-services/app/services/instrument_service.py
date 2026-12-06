"""
Instrument discovery and metadata retrieval from the MT5 terminal.

READ-ONLY. No execution functions.
"""
from __future__ import annotations

import logging
from decimal import Decimal

from app.models.instrument import InstrumentInfo
from app.mt5.connection import Mt5ConnectionManager

logger = logging.getLogger(__name__)

try:
    import MetaTrader5 as mt5
    MT5_AVAILABLE = True
except ImportError:
    mt5 = None  # type: ignore[assignment]
    MT5_AVAILABLE = False


class InstrumentService:

    def __init__(self, connection: Mt5ConnectionManager) -> None:
        self._connection = connection

    def get_all_symbols(self) -> list[InstrumentInfo]:
        """
        Return all symbols available in the MT5 terminal.
        Returns an empty list if MT5 is unavailable.
        """
        if not MT5_AVAILABLE or not self._connection.ensure_connected():
            logger.warning("MT5 not available — cannot retrieve symbols.")
            return []

        try:
            symbols = mt5.symbols_get()
            if symbols is None:
                logger.warning("mt5.symbols_get() returned None.")
                return []

            result = []
            for s in symbols:
                try:
                    result.append(self._to_model(s))
                except Exception as exc:
                    logger.debug("Skipped symbol %s: %s", getattr(s, "name", "?"), exc)
            return result
        except Exception as exc:
            logger.error("Error retrieving symbols: %s", exc)
            return []

    def get_symbol(self, symbol: str) -> InstrumentInfo | None:
        """Return metadata for a single symbol. Returns None if not found."""
        if not MT5_AVAILABLE or not self._connection.ensure_connected():
            return None

        try:
            info = mt5.symbol_info(symbol)
            if info is None:
                logger.debug("Symbol not found in MT5: %s", symbol)
                return None
            return self._to_model(info)
        except Exception as exc:
            logger.error("Error fetching symbol %s: %s", symbol, exc)
            return None

    # ── Internal ──────────────────────────────────────────────────────────────

    @staticmethod
    def _to_model(s: Any) -> InstrumentInfo:  # type: ignore[name-defined]
        return InstrumentInfo(
            symbol=s.name,
            description=getattr(s, "description", ""),
            currency_base=getattr(s, "currency_base", ""),
            currency_profit=getattr(s, "currency_profit", ""),
            digits=getattr(s, "digits", 5),
            volume_min=Decimal(str(s.volume_min)) if getattr(s, "volume_min", None) is not None else None,
            volume_max=Decimal(str(s.volume_max)) if getattr(s, "volume_max", None) is not None else None,
            volume_step=Decimal(str(s.volume_step)) if getattr(s, "volume_step", None) is not None else None,
            trade_contract_size=Decimal(str(s.trade_contract_size))
                if getattr(s, "trade_contract_size", None) is not None else None,
        )
