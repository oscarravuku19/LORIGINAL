"""
Historical and live candle data retrieval from the MT5 terminal.

READ-ONLY. No order_send, no execution, no position modification.
"""
from __future__ import annotations

import logging
from datetime import datetime, timezone
from decimal import ROUND_HALF_EVEN, Decimal, InvalidOperation

from app.models.candle import CandleData, TickData
from app.mt5.connection import Mt5ConnectionManager
from app.mt5.server_time import MIN_RAW, epoch_seconds, initial_window, legacy_open_time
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
        server_from: int | None = None,
        server_to: int | None = None,
    ) -> list[CandleData]:
        """
        Fetch OHLCV candles from MT5. Times are RAW broker server wall clock (see app/mt5/server_time.py).

        Retrieval modes. Every result is ascending by server_time_raw, de-duplicated, and never
        contains bars after MT5's current bar:

        1. server_from [, server_to]  (raw server seconds, explicit domain; preferred)
           Half-open window [server_from, server_to); server_to omitted = up to MT5's current bar.
           Returns the FIRST `limit` bars of the window (forward). Page with server_from = last raw + 1.
        2. from_dt and to_dt (legacy) Inclusive [from, to], MT5 copy_rates_range semantics.
        3. from_dt only (legacy)      FORWARD: the first `limit` bars with open >= from.
           (Fixes D12/D13: MT5 copy_rates_from returns bars ending AT from, i.e. backwards.)
        4. nothing                    The most recent `limit` bars.

        Legacy datetimes must carry an explicit offset; their epoch is compared with raw server
        time, exactly as before (no hidden shift). Naive datetimes raise AmbiguousDatetimeError.
        Returns [] if MT5 is unavailable or has no data. Never fabricates data.
        """
        start, end_incl, end_excl = _resolve_window(from_dt, to_dt, server_from, server_to)

        if not MT5_AVAILABLE:
            logger.warning("MT5 package not installed — cannot fetch candles.")
            return []

        if not self._connection.ensure_connected():
            logger.warning("MT5 not connected — cannot fetch candles for %s %s.", symbol, timeframe)
            return []

        tf = get_mt5_timeframe(timeframe)

        # Resolve canonical instruments (for example EURUSD) to the exact broker
        # symbol (for example EURUSDm) before every MT5 data operation.
        try:
            resolver = getattr(self._connection, "resolve_symbol", None)
            broker_symbol = resolver(symbol) if callable(resolver) else symbol
            if not mt5.symbol_select(broker_symbol, True):
                logger.warning("symbol_select('%s') failed: %s", broker_symbol, mt5.last_error())
        except (RuntimeError, ValueError) as exc:
            logger.warning("Could not resolve MT5 symbol %s: %s", symbol, exc)
            return []

        tfl = timeframe.upper()
        try:
            if start is None:
                rates = mt5.copy_rates_from_pos(broker_symbol, tf, 0, limit)
                current = int(rates[-1]["time"]) if rates is not None and len(rates) else None
                lo, hi_excl, take = None, None, None
            else:
                current = _current_bar_time(broker_symbol, tf)
                if end_incl is not None:  # legacy inclusive range: unchanged semantics, raw int bounds
                    rates = mt5.copy_rates_range(broker_symbol, tf, start, end_incl)
                    lo, hi_excl, take = start, end_incl + 1, None
                else:
                    cap = end_excl - 1 if end_excl is not None else None
                    if current is not None:
                        cap = current if cap is None else min(cap, current)
                    rates = _forward_rates(broker_symbol, tf, tfl, start, cap, limit)
                    lo, hi_excl, take = start, end_excl, limit
        except Exception as exc:
            logger.error("MT5 copy_rates call failed for %s %s: %s", broker_symbol, timeframe, exc)
            return []

        # None means MT5 returned an error — log it and return empty.
        # An empty array (len == 0) means no data in the requested range — also valid.
        if rates is None:
            err = mt5.last_error()
            logger.warning(
                "MT5 returned None for %s %s (from=%s, to=%s, limit=%d). last_error: %s",
                broker_symbol, timeframe, from_dt, to_dt, limit, err,
            )
            return []

        if len(rates) == 0:
            logger.debug("MT5 returned 0 candles for %s %s.", broker_symbol, timeframe)
            return []

        candles: list[CandleData] = []
        rejected = 0
        digits = symbol_digits(broker_symbol)

        for r in _clean_rates(rates, broker_symbol, timeframe, lo, hi_excl, current):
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
                    open_time=legacy_open_time(raw_time),
                    server_time_raw=raw_time,
                    is_current_bar=(current == raw_time) if current is not None else None,
                    open=mt5_price(raw_open, digits),
                    high=mt5_price(raw_high, digits),
                    low=mt5_price(raw_low, digits),
                    close=mt5_price(raw_close, digits),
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

        if take is not None:
            candles = candles[:take]
        logger.info("Fetched %d candles for %s %s.", len(candles), broker_symbol, timeframe)
        return candles

    def get_latest_tick(self, symbol: str) -> TickData | None:
        """
        Retrieve the most recent tick (bid/ask) for a symbol.
        READ-ONLY. Returns None if unavailable.
        """
        if not MT5_AVAILABLE or not self._connection.ensure_connected():
            return None

        # Resolve canonical symbol names to the broker's exact terminal symbol.
        try:
            resolver = getattr(self._connection, "resolve_symbol", None)
            broker_symbol = resolver(symbol) if callable(resolver) else symbol
            mt5.symbol_select(broker_symbol, True)
        except (RuntimeError, ValueError) as exc:
            logger.warning("Could not resolve MT5 tick symbol %s: %s", symbol, exc)
            return None

        try:
            tick = mt5.symbol_info_tick(broker_symbol)
            if tick is None:
                err = mt5.last_error()
                logger.warning("No tick data for %s. last_error: %s", broker_symbol, err)
                return None

            digits = symbol_digits(broker_symbol)
            bid = mt5_price(tick.bid, digits)
            ask = mt5_price(tick.ask, digits)
            raw_s = int(tick.time)
            raw_ms = int(getattr(tick, "time_msc", 0) or 0)
            return TickData(
                time=legacy_open_time(raw_s),
                server_time_raw=raw_s,
                # time_msc must agree with time; otherwise report seconds only (never invent milliseconds).
                time_msc=raw_ms if raw_ms // 1000 == raw_s else None,
                bid=bid,
                ask=ask,
                last=mt5_price(tick.last, digits) if tick.last else None,
                spread_points=spread_in_points(bid, ask, digits),
                digits=digits,
            )
        except Exception as exc:
            logger.error("Error fetching tick for %s: %s", broker_symbol, exc)
            return None


# ── Helpers ───────────────────────────────────────────────────────────────────

def mt5_price(value: float, digits: int | None) -> Decimal:
    """
    Convert an MT5 double price to a Decimal at the instrument's precision.

    MT5 doubles carry binary noise (live: 1.0830899999999999 for 1.08309). Quantizing the exact
    binary value to `digits` places removes the noise and keeps significant trailing zeros
    (1.083 -> "1.08300"). Without known digits, the shortest float repr is used (legacy behaviour).
    """
    if digits is None or not 0 <= digits <= 10:
        return Decimal(str(value))
    return Decimal(value).quantize(Decimal(1).scaleb(-digits), rounding=ROUND_HALF_EVEN)


def spread_in_points(bid: Decimal, ask: Decimal, digits: int | None) -> int | None:
    """(ask - bid) in MT5 points, computed from the rounded prices."""
    if digits is None or not 0 <= digits <= 10:
        return None
    try:
        return int((ask - bid).scaleb(digits).to_integral_value(rounding=ROUND_HALF_EVEN))
    except InvalidOperation:
        return None


def symbol_digits(symbol: str) -> int | None:
    """MT5 `digits` for a symbol, or None if unavailable. Read-only."""
    if not MT5_AVAILABLE:
        return None
    try:
        info = mt5.symbol_info(symbol)
    except Exception:
        return None
    d = getattr(info, "digits", None) if info is not None else None
    return int(d) if isinstance(d, int) and 0 <= d <= 10 else None


def _resolve_window(
    from_dt: datetime | None, to_dt: datetime | None, server_from: int | None, server_to: int | None,
) -> tuple[int | None, int | None, int | None]:
    """
    Validate request arguments and return (start, end_inclusive, end_exclusive) in raw server seconds.
    Raises AmbiguousDatetimeError for naive datetimes and ValueError for inconsistent arguments.
    """
    if server_from is not None or server_to is not None:
        if from_dt is not None or to_dt is not None:
            raise ValueError("Use either server_from/server_to or from/to, not both.")
        if server_from is None:
            raise ValueError("server_to requires server_from.")
        if server_from < MIN_RAW:
            raise ValueError(f"server_from {server_from} is before {MIN_RAW} (2000-01-01).")
        if server_to is not None and server_to <= server_from:
            raise ValueError("server_to must be greater than server_from (half-open window).")
        return server_from, None, server_to
    if to_dt is not None and from_dt is None:
        raise ValueError("'to' requires 'from'.")
    if from_dt is None:
        return None, None, None
    start = epoch_seconds(from_dt)
    if to_dt is None:
        return start, None, None
    end = epoch_seconds(to_dt)
    if end < start:
        raise ValueError("'to' must not be before 'from'.")
    return start, end, None


def _current_bar_time(symbol: str, tf: int) -> int | None:
    """Raw open time of MT5's current bar for this timeframe, or None if unavailable."""
    r = mt5.copy_rates_from_pos(symbol, tf, 0, 1)
    return int(r[-1]["time"]) if r is not None and len(r) else None


def _forward_rates(symbol: str, tf: int, tfl: str, start: int, cap: int | None, limit: int):
    """
    Bars with open time in [start, cap] in chronological order, growing the window until at least
    `limit` bars are found or the cap (MT5's current bar / requested end) is reached.
    Uses only copy_rates_range with integer raw bounds (no datetime, no local-zone shift).
    """
    if cap is not None and cap < start:
        return []  # requested start is after the cap: no bars, no MT5 call
    window = initial_window(tfl, limit)
    max_window = 50 * 366 * 86_400
    while True:
        hi = start + window - 1
        if cap is not None:
            hi = min(hi, cap)
        rates = mt5.copy_rates_range(symbol, tf, start, hi)
        if rates is None:
            return None
        if len(rates) >= limit or (cap is not None and hi >= cap) or window >= max_window:
            return rates
        window *= 2


def _clean_rates(rates, symbol: str, timeframe: str, lo: int | None, hi_excl: int | None, current: int | None):
    """
    Order and filter MT5 rows: drop rows outside [lo, hi_excl), after MT5's current bar, or with
    implausible times; collapse exact duplicate rows; drop BOTH rows when the same open time carries
    different values (never guess which one is right).
    """
    by_time: dict[int, list] = {}
    for r in rates:
        t = int(r["time"])
        if t < MIN_RAW or (lo is not None and t < lo) or (hi_excl is not None and t >= hi_excl):
            continue
        if current is not None and t > current:
            logger.error("Dropped future bar %s %s at raw %d (current bar %d).", symbol, timeframe, t, current)
            continue
        by_time.setdefault(t, []).append(r)
    out = []
    for t in sorted(by_time):
        rows = by_time[t]
        if len(rows) > 1:
            if any(_row_key(x) != _row_key(rows[0]) for x in rows[1:]):
                logger.error("Conflicting duplicate bars %s %s at raw %d dropped (%d rows).", symbol, timeframe, t, len(rows))
                continue
        out.append(rows[0])
    return out


def _row_key(r) -> tuple:
    return tuple(r[name].item() if hasattr(r[name], "item") else r[name] for name in r.dtype.names)
