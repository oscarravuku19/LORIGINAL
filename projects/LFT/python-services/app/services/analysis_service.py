"""
Market analysis engine.

Computes technical indicators, swing points, support/resistance levels
and market classifications from OHLCV data.

DESIGN PRINCIPLES:
- All calculations are deterministic: same input → same output.
- Insufficient data is reported, never silently ignored or fabricated.
- Each indicator documents its minimum data requirement.
- No MT5 connection needed — operates purely on the OHLCV arrays passed in.
- No order execution. No trading signal generation (Phase 4+).
"""
from __future__ import annotations

import logging
from datetime import datetime
from decimal import Decimal, ROUND_HALF_UP
from typing import List, Sequence

from app.models.analysis import (
    AnalysisRequest, AnalysisResponse,
    IndicatorPoint, MarketClassification,
    OhlcvBar, SrLevelType, SupportResistanceLevel,
    SwingPoint, SwingType,
    MarketStructureEvent, StructureDirection, StructureEventType,
    FairValueGap, FairValueGapStatus, FvgDirection,
    LiquidityZone, LiquidityZoneType,
    TrendDirection, TrendStrength, VolatilityRegime,
)

logger = logging.getLogger(__name__)

_D = Decimal


# ── Public entry point ────────────────────────────────────────────────────────

def analyse(request: AnalysisRequest) -> AnalysisResponse:
    """
    Run all configured indicators and classifiers on the provided OHLCV bars.
    Returns a complete AnalysisResponse. Never raises on insufficient data —
    adds a warning string instead.
    """
    bars = request.bars
    n = len(bars)
    warnings: list[str] = []

    closes = [float(b.close) for b in bars]
    highs  = [float(b.high)  for b in bars]
    lows   = [float(b.low)   for b in bars]
    times  = [b.open_time    for b in bars]

    indicators:      list[IndicatorPoint]         = []
    classifications: list[MarketClassification]   = []

    # ── EMA ───────────────────────────────────────────────────────────────────
    ema_series: dict[int, list[float | None]] = {}
    for period in request.ema_periods:
        min_bars = period
        if n < min_bars:
            warnings.append(
                f"EMA({period}) requires at least {min_bars} bars; "
                f"only {n} available — skipped."
            )
            ema_series[period] = [None] * n
            continue
        values = _ema(closes, period)
        ema_series[period] = values
        for i, v in enumerate(values):
            if v is not None:
                indicators.append(IndicatorPoint(
                    open_time=times[i],
                    indicator="EMA",
                    period=period,
                    value=_dec(v),
                ))

    # ── RSI ───────────────────────────────────────────────────────────────────
    rsi_period = request.rsi_period
    # RSI needs period+1 price changes = period+1 bars minimum
    rsi_min = rsi_period + 1
    rsi_values: list[float | None] = [None] * n
    if n < rsi_min:
        warnings.append(
            f"RSI({rsi_period}) requires at least {rsi_min} bars; "
            f"only {n} available — skipped."
        )
    else:
        rsi_values = _rsi(closes, rsi_period)
        for i, v in enumerate(rsi_values):
            if v is not None:
                indicators.append(IndicatorPoint(
                    open_time=times[i],
                    indicator="RSI",
                    period=rsi_period,
                    value=_dec(v),
                ))

    # ── ATR ───────────────────────────────────────────────────────────────────
    atr_period = request.atr_period
    # ATR needs period+1 bars (need previous close for first True Range)
    atr_min = atr_period + 1
    atr_values: list[float | None] = [None] * n
    if n < atr_min:
        warnings.append(
            f"ATR({atr_period}) requires at least {atr_min} bars; "
            f"only {n} available — skipped."
        )
    else:
        atr_values = _atr(highs, lows, closes, atr_period)
        for i, v in enumerate(atr_values):
            if v is not None:
                indicators.append(IndicatorPoint(
                    open_time=times[i],
                    indicator="ATR",
                    period=atr_period,
                    value=_dec(v),
                ))

    # ── ADX / DI+ / DI- ───────────────────────────────────────────────────────
    adx_period = request.adx_period
    # ADX needs 2*period bars to stabilise Wilder smoothing
    adx_min = 2 * adx_period
    adx_values:   list[float | None] = [None] * n
    di_plus_vals: list[float | None] = [None] * n
    di_minus_vals: list[float | None] = [None] * n
    if n < adx_min:
        warnings.append(
            f"ADX({adx_period}) requires at least {adx_min} bars; "
            f"only {n} available — skipped."
        )
    else:
        adx_values, di_plus_vals, di_minus_vals = _adx(highs, lows, closes, adx_period)
        for i, v in enumerate(adx_values):
            if v is not None:
                indicators.append(IndicatorPoint(
                    open_time=times[i], indicator="ADX",
                    period=adx_period, value=_dec(v),
                ))
        for i, v in enumerate(di_plus_vals):
            if v is not None:
                indicators.append(IndicatorPoint(
                    open_time=times[i], indicator="DI_PLUS",
                    period=adx_period, value=_dec(v),
                ))
        for i, v in enumerate(di_minus_vals):
            if v is not None:
                indicators.append(IndicatorPoint(
                    open_time=times[i], indicator="DI_MINUS",
                    period=adx_period, value=_dec(v),
                ))

    # ── Swing points ──────────────────────────────────────────────────────────
    lookback = request.swing_lookback
    swing_points: list[SwingPoint] = []
    if n < 2 * lookback + 1:
        warnings.append(
            f"Swing detection (lookback={lookback}) requires at least "
            f"{2 * lookback + 1} bars; only {n} available — skipped."
        )
    else:
        swing_points = _detect_swings(bars, lookback)

    # ── BOS / CHOCH market structure ─────────────────────────────────────────
    structure_events: list[MarketStructureEvent] = []
    if swing_points:
        structure_events = _detect_market_structure(
            bars, swing_points, lookback
        )

    # ── Liquidity pools (equal highs / equal lows) ─────────────────────────────
    fvg_zones = _detect_fair_value_gaps(bars)
    liquidity_zones = _detect_liquidity_zones(bars, swing_points, lookback)
    sr_levels: list[SupportResistanceLevel] = []
    if swing_points:
        sr_levels = _cluster_sr_levels(swing_points, closes[-1] if closes else 0.0)

    # ── Market classification (per bar where all indicators available) ─────────
    # Use the most recent EMA period available for trend direction
    sorted_ema_periods = sorted(request.ema_periods)
    for i in range(n):
        adx_v  = adx_values[i]
        atr_v  = atr_values[i]
        close_f = closes[i]

        # Need at least ADX and one EMA to classify
        # Use the smallest configured EMA period as short, largest as long
        ema_short = ema_series[sorted_ema_periods[0]][i] if sorted_ema_periods else None
        ema_long  = ema_series[sorted_ema_periods[-1]][i] if len(sorted_ema_periods) > 1 else None

        if adx_v is None:
            continue   # not enough data at this point

        trend_dir = _classify_trend_direction(adx_v, ema_short, ema_long, close_f)
        trend_str = _classify_trend_strength(adx_v)

        atr_pct: float | None = None
        if atr_v is not None and close_f > 0:
            atr_pct = (atr_v / close_f) * 100.0

        vol_regime = _classify_volatility(atr_pct)

        classifications.append(MarketClassification(
            open_time=times[i],
            trend_direction=trend_dir,
            trend_strength=trend_str,
            volatility_regime=vol_regime,
            adx_value=_dec(adx_v),
            atr_value=_dec(atr_v) if atr_v is not None else None,
            atr_percent=_dec(atr_pct) if atr_pct is not None else None,
        ))

    if warnings:
        logger.warning("Analysis warnings for %s %s: %s",
                       request.symbol, request.timeframe, "; ".join(warnings))

    return AnalysisResponse(
        symbol=request.symbol,
        timeframe=request.timeframe,
        bars_analysed=n,
        indicators=indicators,
        swing_points=swing_points,
        structure_events=structure_events,
        fvg_zones=fvg_zones,
        liquidity_zones=liquidity_zones,
        sr_levels=sr_levels,
        classifications=classifications,
        insufficient_data_warnings=warnings,
    )


# ── Indicator calculations ────────────────────────────────────────────────────

def _ema(closes: list[float], period: int) -> list[float | None]:
    """
    Exponential Moving Average using Wilder-style smoothing multiplier:
        k = 2 / (period + 1)
        EMA[0] = SMA of first `period` closes
        EMA[i] = close[i] * k + EMA[i-1] * (1 - k)

    Minimum data: `period` bars.
    Returns None for positions before the first valid EMA.
    """
    result: list[float | None] = [None] * len(closes)
    if len(closes) < period:
        return result
    k = 2.0 / (period + 1)
    # Seed with simple average of first `period` bars
    seed = sum(closes[:period]) / period
    result[period - 1] = seed
    for i in range(period, len(closes)):
        result[i] = closes[i] * k + result[i - 1] * (1 - k)  # type: ignore[operator]
    return result


def _rsi(closes: list[float], period: int) -> list[float | None]:
    """
    Relative Strength Index using Wilder smoothed averages.
        RS = Wilder_avg_gain / Wilder_avg_loss over `period` bars
        RSI = 100 - 100 / (1 + RS)

    Minimum data: period+1 bars (need at least `period` changes).
    Returns 50.0 when avg_loss is 0 (all gains — typically returns 100 but
    50 is a safer sentinel when data is minimal; full 100 is set explicitly).
    """
    n = len(closes)
    result: list[float | None] = [None] * n
    if n <= period:
        return result

    changes = [closes[i] - closes[i - 1] for i in range(1, n)]

    # Seed average gain/loss with simple mean of first `period` changes
    gains  = [max(c, 0.0) for c in changes[:period]]
    losses = [abs(min(c, 0.0)) for c in changes[:period]]
    avg_gain = sum(gains) / period
    avg_loss = sum(losses) / period

    def _rsi_from(ag: float, al: float) -> float:
        if al == 0.0:
            return 100.0
        rs = ag / al
        return 100.0 - 100.0 / (1.0 + rs)

    result[period] = _rsi_from(avg_gain, avg_loss)

    for i in range(period + 1, n):
        chg = changes[i - 1]
        g = max(chg, 0.0)
        l = abs(min(chg, 0.0))
        avg_gain = (avg_gain * (period - 1) + g) / period
        avg_loss = (avg_loss * (period - 1) + l) / period
        result[i] = _rsi_from(avg_gain, avg_loss)

    return result


def _true_range(high: float, low: float, prev_close: float) -> float:
    """
    True Range = max(H-L, |H-prev_C|, |L-prev_C|)
    """
    return max(high - low, abs(high - prev_close), abs(low - prev_close))


def _atr(highs: list[float], lows: list[float], closes: list[float],
         period: int) -> list[float | None]:
    """
    Average True Range using Wilder smoothing.
        ATR[0] = simple mean of first `period` True Ranges
        ATR[i] = (ATR[i-1] * (period-1) + TR[i]) / period

    Minimum data: period+1 bars.
    """
    n = len(closes)
    result: list[float | None] = [None] * n
    if n <= period:
        return result

    trs = [_true_range(highs[i], lows[i], closes[i - 1]) for i in range(1, n)]
    # Seed with SMA of first `period` TRs
    seed = sum(trs[:period]) / period
    result[period] = seed

    for i in range(period + 1, n):
        result[i] = (result[i - 1] * (period - 1) + trs[i - 1]) / period  # type: ignore[operator]

    return result


def _adx(highs: list[float], lows: list[float], closes: list[float],
         period: int) -> tuple[list[float | None], list[float | None], list[float | None]]:
    """
    Average Directional Index with +DI and -DI.

    Algorithm (Wilder):
    1. Compute True Range, +DM, -DM for each bar.
    2. Smooth with Wilder's N-period average.
    3. +DI = 100 * smoothed(+DM) / smoothed(TR)
    4. -DI = 100 * smoothed(-DM) / smoothed(TR)
    5. DX  = 100 * |+DI - -DI| / (+DI + -DI)
    6. ADX = Wilder smoothing of DX over `period` bars.

    Minimum data: 2*period bars (period for DI smoothing + period for ADX smoothing).
    """
    n = len(closes)
    adx_r:    list[float | None] = [None] * n
    di_plus:  list[float | None] = [None] * n
    di_minus: list[float | None] = [None] * n

    if n < 2 * period:
        return adx_r, di_plus, di_minus

    trs: list[float] = []
    dms_plus: list[float] = []
    dms_minus: list[float] = []

    for i in range(1, n):
        tr = _true_range(highs[i], lows[i], closes[i - 1])
        up   = highs[i]  - highs[i - 1]
        down = lows[i - 1] - lows[i]
        plus_dm  = up   if (up > down and up > 0)   else 0.0
        minus_dm = down if (down > up and down > 0) else 0.0
        trs.append(tr)
        dms_plus.append(plus_dm)
        dms_minus.append(minus_dm)

    # Seed Wilder smoothed sums
    atr_s  = sum(trs[:period])
    adm_p  = sum(dms_plus[:period])
    adm_m  = sum(dms_minus[:period])

    dx_values: list[float] = []

    def _di_adx(ap: float, am: float, at: float) -> tuple[float, float, float]:
        dip   = 100.0 * ap / at if at != 0 else 0.0
        dim   = 100.0 * am / at if at != 0 else 0.0
        denom = dip + dim
        dx    = 100.0 * abs(dip - dim) / denom if denom != 0 else 0.0
        return dip, dim, dx

    for i in range(period, len(trs)):
        atr_s = atr_s - atr_s / period + trs[i]
        adm_p = adm_p - adm_p / period + dms_plus[i]
        adm_m = adm_m - adm_m / period + dms_minus[i]
        dip, dim, dx = _di_adx(adm_p, adm_m, atr_s)
        # Offset: i in trs corresponds to candle index i+1
        bar_idx = i + 1
        di_plus[bar_idx]  = dip
        di_minus[bar_idx] = dim
        dx_values.append(dx)

    # Compute ADX: Wilder smoothing of DX values
    # We have len(trs) - period DX values, starting at bar index period+1
    if len(dx_values) >= period:
        adx_seed = sum(dx_values[:period]) / period
        base_bar = 2 * period  # first bar index with a valid ADX
        if base_bar < n:
            adx_r[base_bar] = adx_seed
        for j in range(period, len(dx_values)):
            bar_idx = j + period + 1
            if bar_idx < n:
                adx_r[bar_idx] = (adx_r[bar_idx - 1] * (period - 1) + dx_values[j]) / period  # type: ignore[operator]

    return adx_r, di_plus, di_minus


# ── Swing point detection ─────────────────────────────────────────────────────

def _detect_swings(bars: list[OhlcvBar], lookback: int) -> list[SwingPoint]:
    """
    Detect swing highs and lows.

    A swing HIGH at index i:
        bars[i].high >= bars[j].high for all j in [i-lookback, i+lookback], j != i
    A swing LOW at index i:
        bars[i].low  <= bars[j].low  for all j in [i-lookback, i+lookback], j != i

    - Points with the full lookback window on both sides are `confirmed=True`.
    - Points at the edges (last `lookback` bars) are `confirmed=False` because
      future bars may invalidate them.
    - Equal values: a swing is valid if the pivot is >= (high) or <= (low) all neighbours.
    """
    n = len(bars)
    result: list[SwingPoint] = []

    for i in range(lookback, n):
        left_start  = i - lookback
        right_end   = min(i + lookback, n - 1)
        confirmed   = (i + lookback) < n

        h = float(bars[i].high)
        l = float(bars[i].low)

        is_swing_high = all(
            h >= float(bars[j].high)
            for j in range(left_start, right_end + 1) if j != i
        )
        is_swing_low = all(
            l <= float(bars[j].low)
            for j in range(left_start, right_end + 1) if j != i
        )

        if is_swing_high:
            result.append(SwingPoint(
                open_time=bars[i].open_time,
                swing_type=SwingType.HIGH,
                price=bars[i].high,
                lookback=lookback,
                confirmed=confirmed,
            ))

        if is_swing_low:
            result.append(SwingPoint(
                open_time=bars[i].open_time,
                swing_type=SwingType.LOW,
                price=bars[i].low,
                lookback=lookback,
                confirmed=confirmed,
            ))

    return result


# ── BOS / CHOCH market structure ──────────────────────────────────────────────

def _detect_market_structure(
    bars: list[OhlcvBar],
    swing_points: list[SwingPoint],
    lookback: int,
) -> list[MarketStructureEvent]:
    """
    Detect close-confirmed breaks of confirmed swing levels.

    A swing at index p becomes usable only after its confirmation candle
    at p + lookback has completed. A break can only occur on a later bar.
    Wick-only penetrations do not count.

    The first break establishes the initial bias and is classified as BOS.
    A break against the established bias is classified as CHOCH.
    A break in the established direction is classified as BOS.

    If one candle closes through both an eligible high and low level,
    that candle is ignored as structurally ambiguous.
    """
    if not bars or not swing_points:
        return []

    index_by_time = {bar.open_time: i for i, bar in enumerate(bars)}
    eligible: list[tuple[int, int, SwingPoint]] = []

    for swing in swing_points:
        if not swing.confirmed:
            continue
        pivot_index = index_by_time.get(swing.open_time)
        if pivot_index is None:
            continue

        confirmation_index = pivot_index + lookback
        if confirmation_index < len(bars):
            eligible.append((pivot_index, confirmation_index, swing))

    eligible.sort(key=lambda item: (item[1], item[0]))

    consumed: set[datetime] = set()
    bias: StructureDirection | None = None
    events: list[MarketStructureEvent] = []

    for bar_index, bar in enumerate(bars):
        crossed_highs = [
            item for item in eligible
            if item[2].swing_type == SwingType.HIGH
            and item[2].open_time not in consumed
            and item[1] < bar_index
            and bar_index > 0 and bars[bar_index - 1].close <= item[2].price and bar.close > item[2].price
        ]
        crossed_lows = [
            item for item in eligible
            if item[2].swing_type == SwingType.LOW
            and item[2].open_time not in consumed
            and item[1] < bar_index
            and bar_index > 0 and bars[bar_index - 1].close >= item[2].price and bar.close < item[2].price
        ]

        # Do not invent an ordering when both sides break on one candle.
        if bool(crossed_highs) == bool(crossed_lows):
            continue

        direction = (
            StructureDirection.BULLISH if crossed_highs
            else StructureDirection.BEARISH
        )
        candidates = crossed_highs if crossed_highs else crossed_lows
        pivot_index, confirmation_index, swing = max(
            candidates, key=lambda item: item[0]
        )

        event_type = (
            StructureEventType.CHOCH
            if bias is not None and direction != bias
            else StructureEventType.BOS
        )

        confirmation_time = bars[confirmation_index].open_time
        events.append(MarketStructureEvent(
            event_type=event_type,
            direction=direction,
            level_price=swing.price,
            pivot_time=swing.open_time,
            confirmation_time=confirmation_time,
            break_time=bar.open_time,
            close_price=bar.close,
            description=(
                f"{event_type.value}: {direction.value.lower()} close "
                f"broke confirmed {swing.swing_type.value.lower()} "
                f"at {swing.price}"
            ),
        ))

        consumed.add(swing.open_time)
        bias = direction

    return events


# ── Support / Resistance clustering ──────────────────────────────────────────



def _detect_fair_value_gaps(
    bars: list[OhlcvBar],
) -> list[FairValueGap]:
    """Detect three-candle Fair Value Gaps and subsequent mitigation."""
    zones: list[FairValueGap] = []

    for i in range(2, len(bars)):
        first = bars[i - 2]
        formation = bars[i]

        direction = None
        lower = None
        upper = None

        if formation.low > first.high:
            direction = FvgDirection.BULLISH
            lower = first.high
            upper = formation.low
        elif formation.high < first.low:
            direction = FvgDirection.BEARISH
            lower = formation.high
            upper = first.low

        if direction is None:
            continue

        mitigation_time = None
        status = FairValueGapStatus.ACTIVE

        # The formation candle cannot mitigate its own FVG.
        for later in bars[i + 1:]:
            if direction == FvgDirection.BULLISH:
                touched = later.low <= upper
                fully_filled = later.low <= lower
            else:
                touched = later.high >= lower
                fully_filled = later.high >= upper

            if touched and mitigation_time is None:
                mitigation_time = later.open_time

            if fully_filled:
                status = FairValueGapStatus.FILLED
                break
            if touched:
                status = FairValueGapStatus.PARTIALLY_FILLED

        zones.append(FairValueGap(
            direction=direction,
            lower_price=lower,
            upper_price=upper,
            gap_size=upper - lower,
            first_candle_time=first.open_time,
            formation_time=formation.open_time,
            mitigation_time=mitigation_time,
            status=status,
        ))

    return zones



# ── Liquidity pool detection ─────────────────────────────────────────────────

def _detect_liquidity_zones(
    bars: list[OhlcvBar],
    swings: list[SwingPoint],
    lookback: int,
    tolerance_fraction: float = 0.25,
) -> list[LiquidityZone]:
    """
    Detect equal-high / equal-low liquidity pools from confirmed swing points.

    Price tolerance is 25% of the median candle range in the analysed window.
    Only confirmed pivots are considered, and pivots must be separated by at
    least one full lookback window so a flat multi-candle plateau is not counted
    as several independent touches. This is descriptive analysis only; it does
    not predict a sweep or create a trading signal.
    """
    if len(bars) < 2 * lookback + 1 or not swings:
        return []

    ranges = sorted(float(bar.high - bar.low) for bar in bars if bar.high > bar.low)
    if not ranges:
        return []
    median_range = ranges[len(ranges) // 2]
    tolerance_value = median_range * tolerance_fraction
    if tolerance_value <= 0:
        return []

    confirmed_highs = sum(
        1 for swing in swings
        if swing.confirmed and swing.swing_type == SwingType.HIGH
    )
    confirmed_lows = sum(
        1 for swing in swings
        if swing.confirmed and swing.swing_type == SwingType.LOW
    )
    zones: list[LiquidityZone] = []
    largest_cluster_sizes: list[int] = []
    for swing_type, zone_type in (
        (SwingType.HIGH, LiquidityZoneType.EQUAL_HIGHS),
        (SwingType.LOW, LiquidityZoneType.EQUAL_LOWS),
    ):
        pivots = sorted(
            (s for s in swings if s.confirmed and s.swing_type == swing_type),
            key=lambda s: s.open_time,
        )
        # Build price clusters around a stable first-pivot anchor.
        clusters: list[list[SwingPoint]] = []
        for pivot in pivots:
            placed = False
            for cluster in clusters:
                anchor = float(cluster[0].price)
                if abs(float(pivot.price) - anchor) > tolerance_value:
                    continue
                if all(
                    abs((pivot.open_time - member.open_time).total_seconds())
                    >= lookback * _timeframe_seconds_hint(bars)
                    for member in cluster
                ):
                    cluster.append(pivot)
                    placed = True
                    break
            if not placed:
                clusters.append([pivot])

        largest_cluster_sizes.append(
            max((len(cluster) for cluster in clusters), default=0)
        )
        for cluster in clusters:
            if len(cluster) < 2:
                continue
            prices = [float(p.price) for p in cluster]
            level = sum(prices) / len(prices)
            # Keep the band narrow enough to represent the matching pool while
            # including every accepted pivot price.
            half_band = max(tolerance_value / 2.0, (max(prices) - min(prices)) / 2.0)
            zones.append(LiquidityZone(
                zone_type=zone_type,
                level_price=_dec(level),
                zone_low=_dec(level - half_band),
                zone_high=_dec(level + half_band),
                tolerance=_dec(tolerance_value),
                touch_count=len(cluster),
                first_seen_at=min(p.open_time for p in cluster),
                last_seen_at=max(p.open_time for p in cluster),
            ))

    logger.warning(
        "Liquidity diagnostics: bars=%d swings=%d confirmed_highs=%d "
        "confirmed_lows=%d median_range=%.10f tolerance=%.10f "
        "largest_high_cluster=%d largest_low_cluster=%d zones=%d",
        len(bars), len(swings), confirmed_highs, confirmed_lows,
        median_range, tolerance_value,
        largest_cluster_sizes[0], largest_cluster_sizes[1], len(zones),
    )
    return sorted(zones, key=lambda z: z.first_seen_at)


def _timeframe_seconds_hint(bars: list[OhlcvBar]) -> float:
    """Infer bar spacing from timestamps; safely falls back to one second."""
    deltas = sorted(
        (bars[i].open_time - bars[i - 1].open_time).total_seconds()
        for i in range(1, len(bars))
        if bars[i].open_time > bars[i - 1].open_time
    )
    return deltas[len(deltas) // 2] if deltas else 1.0


def _cluster_sr_levels(
    swings: list[SwingPoint],
    current_price: float,
    cluster_pct: float = 0.3,
) -> list[SupportResistanceLevel]:
    """
    Cluster swing highs into resistance and swing lows into support zones.

    Two swing points are merged into the same zone if they are within
    `cluster_pct` percent of each other. The zone boundaries are the min/max
    of the merged prices. Touch count reflects how many swings merged.

    Result is sorted by zone price, with support below current price and
    resistance above.
    """
    highs = sorted(
        [s for s in swings if s.swing_type == SwingType.HIGH],
        key=lambda s: float(s.price)
    )
    lows = sorted(
        [s for s in swings if s.swing_type == SwingType.LOW],
        key=lambda s: float(s.price)
    )

    levels: list[SupportResistanceLevel] = []

    for swing_group, level_type in [
        (highs, SrLevelType.RESISTANCE),
        (lows,  SrLevelType.SUPPORT),
    ]:
        clusters: list[list[SwingPoint]] = []
        for sp in swing_group:
            merged = False
            for cluster in clusters:
                ref = float(cluster[0].price)
                if abs(float(sp.price) - ref) / ref * 100 <= cluster_pct:
                    cluster.append(sp)
                    merged = True
                    break
            if not merged:
                clusters.append([sp])

        for cluster in clusters:
            prices = [float(s.price) for s in cluster]
            times  = [s.open_time for s in cluster]
            levels.append(SupportResistanceLevel(
                level_type=level_type,
                price_zone_low=_dec(min(prices)),
                price_zone_high=_dec(max(prices)),
                touch_count=len(cluster),
                first_seen_at=min(times),
                last_seen_at=max(times),
            ))

    return levels


# ── Market classification ─────────────────────────────────────────────────────

def _classify_trend_direction(
    adx: float,
    ema_short: float | None,
    ema_long: float | None,
    close: float,
) -> TrendDirection:
    """
    Trend direction using EMA alignment and ADX threshold.

    - SIDEWAYS: ADX < 20 (regardless of EMA order).
    - If only one EMA: compare close vs EMA.
    - If two EMAs: compare short vs long.
    """
    if adx < 20.0:
        return TrendDirection.SIDEWAYS

    if ema_short is not None and ema_long is not None:
        if ema_short > ema_long:
            return TrendDirection.BULLISH
        elif ema_short < ema_long:
            return TrendDirection.BEARISH
        else:
            return TrendDirection.SIDEWAYS

    if ema_short is not None:
        if close > ema_short:
            return TrendDirection.BULLISH
        elif close < ema_short:
            return TrendDirection.BEARISH

    # Fallback when no EMA available yet
    return TrendDirection.SIDEWAYS


def _classify_trend_strength(adx: float) -> TrendStrength:
    """
    ADX-based trend strength:
        < 20: WEAK (also used for SIDEWAYS markets)
        20–40: MODERATE
        > 40: STRONG
    """
    if adx >= 40.0:
        return TrendStrength.STRONG
    elif adx >= 20.0:
        return TrendStrength.MODERATE
    else:
        return TrendStrength.WEAK


def _classify_volatility(atr_pct: float | None) -> VolatilityRegime:
    """
    Volatility classification based on ATR as a percentage of close price.
    Thresholds are intentionally generic — they suit most FX pairs and Gold.
        > 0.5% per bar: HIGH
        0.2–0.5%: MEDIUM
        < 0.2%: LOW
    These thresholds should be validated against historical data for each
    instrument before use in live strategy decisions.
    """
    if atr_pct is None:
        return VolatilityRegime.MEDIUM  # neutral fallback when ATR not available
    if atr_pct > 0.5:
        return VolatilityRegime.HIGH
    elif atr_pct > 0.2:
        return VolatilityRegime.MEDIUM
    else:
        return VolatilityRegime.LOW


# ── Helpers ───────────────────────────────────────────────────────────────────

def _dec(v: float | None) -> Decimal:
    """Convert float to Decimal, rounding to 10 decimal places."""
    if v is None:
        return Decimal("0")
    return Decimal(str(round(v, 10)))
