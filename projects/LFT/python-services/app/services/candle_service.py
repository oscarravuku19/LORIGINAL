"""
Historical and live candle data retrieval from the MT5 terminal.

READ-ONLY. No order_send, no execution, no position modification.
"""
from __future__ import annotations

import logging
from datetime import datetime, timezone
from decimal import Decimal

from app.models.candle import CandleData, TickData
from app.mt5.connection import Mt5ConnectionManager
from app.mt5.timeframes import get_mt5_timeframe

logger = logging.getLogger(__name__)

try:
    import MetaTrader5 as mt5
    MT5_AVAILABLE = True
except ImportError:
    mt5 = None  # type: ignore[assignment]
    MT5_AVAILABLE = False


class CandleService:

    def __init__(self, connection: Mt5ConnectionManager) -> None:
        self._connection = connection

    def get_candles(
        self,
        symbol: str,
        timeframe: str,
        from_dt: datetime | None = None,
        to_dt: datetime | None = None,
        limit: int = 500,
    ) -> list[CandleData]:
        """
        Fetch OHLCV candles from MT5.

        - Both from_dt and to_dt provided → copy_rates_range (inclusive range).
        - Only from_dt provided            → copy_rates_from (forward from date).
        - Neither provided                 → copy_rates_from_pos (most recent N).

        All returned timestamps are UTC.
        Returns an empty list if MT5 is unavailable or no data is returned.
        Never fabricates data.
        """
        if not MT5_AVAILABLE:
            logger.warning("MT5 package not installed — cannot fetch candles.")
            return []

        if not self._connection.ensure_connected():
            logger.warning("MT5 not connected — cannot fetch candles for %s %s.", symbol, timeframe)
            return []

        tf = get_mt5_timeframe(timeframe)

        # Ensure the symbol is selected/subscribed in the terminal.
        # Required before copy_rates_* will return data.
        try:
            if not mt5.symbol_select(symbol, True):
                err = mt5.last_error()
                logger.warning("symbol_select('%s') failed: %s", symbol, err)
                # Non-fatal: some brokers succeed on copy_rates_* without select.
        except Exception as exc:
            logger.warning("symbol_select('%s') exception: %s", symbol, exc)

        try:
            if from_dt is not None and to_dt is not None:
                from_utc = _to_utc(from_dt)
                to_utc = _to_utc(to_dt)
                rates = mt5.copy_rates_range(symbol, tf, from_utc, to_utc)
            elif from_dt is not None:
                from_utc = _to_utc(from_dt)
                rates = mt5.copy_rates_from(symbol, tf, from_utc, limit)
            else:
                rates = mt5.copy_rates_from_pos(symbol, tf, 0, limit)

        except Exception as exc:
            logger.error("MT5 copy_rates call failed for %s %s: %s", symbol, timeframe, exc)
            return []

        # None means MT5 returned an error — log it and return empty.
        # An empty array (len == 0) means no data in the requested range — also valid.
        if rates is None:
            err = mt5.last_error()
            logger.warning(
                "MT5 returned None for %s %s (from=%s, to=%s, limit=%d). last_error: %s",
                symbol, timeframe, from_dt, to_dt, limit, err,
            )
            return []

        if len(rates) == 0:
            logger.debug("MT5 returned 0 candles for %s %s.", symbol, timeframe)
            return []

        candles: list[CandleData] = []
        rejected = 0

        for r in rates:
            try:
                # MT5 returns a NumPy structured array.
                # Field access uses r["field"], not r.get("field").
                # Absent fields raise ValueError/KeyError — handle per-candle.
                raw_time        = int(r["time"])
                raw_open        = float(r["open"])
                raw_high        = float(r["high"])
                raw_low         = float(r["low"])
                raw_close       = float(r["close"])
                raw_tick_vol    = int(r["tick_volume"]) if "tick_volume" in r.dtype.names else 0

                # real_volume and spread are present on some brokers, absent on others.
                raw_real_vol: int | None = None
                raw_spread: int | None = None
                if "real_volume" in r.dtype.names:
                    rv = int(r["real_volume"])
                    raw_real_vol = rv if rv > 0 else None
                if "spread" in r.dtype.names:
                    sp = int(r["spread"])
                    raw_spread = sp if sp >= 0 else None

                candle = CandleData(
                    open_time=datetime.fromtimestamp(raw_time, tz=timezone.utc),
                    open=Decimal(str(raw_open)),
                    high=Decimal(str(raw_high)),
                    low=Decimal(str(raw_low)),
                    close=Decimal(str(raw_close)),
                    tick_volume=raw_tick_vol,
                    real_volume=raw_real_vol,
                    spread=raw_spread,
                )
                candles.append(candle)

            except Exception as exc:
                rejected += 1
                logger.warning(
                    "Rejected candle for %s %s: %s — raw: %s",
                    symbol, timeframe, exc, r,
                )

        if rejected:
            logger.warning(
                "Rejected %d of %d candles for %s %s.",
                rejected, len(rates), symbol, timeframe,
            )

        logger.info("Fetched %d candles for %s %s.", len(candles), symbol, timeframe)
        return candles

    def get_latest_tick(self, symbol: str) -> TickData | None:
        """
        Retrieve the most recent tick (bid/ask) for a symbol.
        READ-ONLY. Returns None if unavailable.
        """
        if not MT5_AVAILABLE or not self._connection.ensure_connected():
            return None

        # Ensure symbol is selected before requesting tick data.
        try:
            mt5.symbol_select(symbol, True)
        except Exception:
            pass

        try:
            tick = mt5.symbol_info_tick(symbol)
            if tick is None:
                err = mt5.last_error()
                logger.warning("No tick data for %s. last_error: %s", symbol, err)
                return None

            return TickData(
                time=datetime.fromtimestamp(tick.time, tz=timezone.utc),
                bid=Decimal(str(tick.bid)),
                ask=Decimal(str(tick.ask)),
                last=Decimal(str(tick.last)) if tick.last else None,
                spread_points=None,
            )
        except Exception as exc:
            logger.error("Error fetching tick for %s: %s", symbol, exc)
            return None


# ── Helpers ───────────────────────────────────────────────────────────────────

def _to_utc(dt: datetime) -> datetime:
    """Ensure a datetime is timezone-aware and expressed in UTC."""
    if dt.tzinfo is None:
        # Treat naive datetimes as UTC
        return dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)
