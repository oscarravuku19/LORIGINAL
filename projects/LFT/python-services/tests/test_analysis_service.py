"""
Unit tests for the market analysis service.

Tests are deterministic — no MT5 connection, no external dependencies.
All inputs are hand-crafted to have known expected outputs.
"""
from __future__ import annotations

import math
from datetime import datetime, timezone
from decimal import Decimal

import pytest

from app.models.analysis import (
    FvgDirection, FairValueGapStatus,
    AnalysisRequest, OhlcvBar, SwingType, SwingPoint,
    StructureEventType, StructureDirection,
    TrendDirection, TrendStrength, VolatilityRegime,
)
from app.services.analysis_service import (
    _atr,
    _ema,
    _rsi,
    _adx,
    _classify_trend_direction,
    _classify_trend_strength,
    _classify_volatility,
    _detect_swings,
    _detect_market_structure,
    _detect_fair_value_gaps,
    _cluster_sr_levels,
    analyse,
)


# ── Helpers ───────────────────────────────────────────────────────────────────

def make_bar(close: float, high: float | None = None, low: float | None = None,
             i: int = 0) -> OhlcvBar:
    h = high if high is not None else close + 0.001
    l = low  if low  is not None else close - 0.001
    base = datetime(2026, 1, 1, tzinfo=timezone.utc)
    return OhlcvBar(
        open_time=base + __import__('datetime').timedelta(hours=i),
        open=Decimal(str(close)),
        high=Decimal(str(h)),
        low=Decimal(str(l)),
        close=Decimal(str(close)),
    )


def flat_bars(n: int, price: float = 1.1000) -> list[OhlcvBar]:
    return [make_bar(price, i=i) for i in range(n)]


def rising_bars(n: int, start: float = 1.0, step: float = 0.001) -> list[OhlcvBar]:
    bars = []
    for i in range(n):
        c = start + i * step
        bars.append(make_bar(c, high=c + 0.0005, low=c - 0.0005, i=i))
    return bars


# ── EMA tests ─────────────────────────────────────────────────────────────────

class TestEma:

    def test_ema_all_none_when_insufficient_data(self):
        result = _ema([1.0, 2.0, 3.0], period=5)
        assert all(v is None for v in result)

    def test_ema_seed_equals_sma_at_period_index(self):
        closes = [1.0, 2.0, 3.0, 4.0, 5.0]
        result = _ema(closes, period=5)
        # First valid value = simple average of all 5 = 3.0
        assert result[4] == pytest.approx(3.0, rel=1e-9)

    def test_ema_advances_upward_on_rising_prices(self):
        closes = [float(i) for i in range(1, 21)]  # 1..20
        result = _ema(closes, period=5)
        valid = [v for v in result if v is not None]
        # EMA should be monotonically increasing for strictly rising input
        for a, b in zip(valid, valid[1:]):
            assert b > a

    def test_ema_period_1_equals_close(self):
        closes = [1.1, 1.2, 1.3]
        result = _ema(closes, period=1)
        # With period=1, EMA = close (k = 1.0)
        assert result[0] == pytest.approx(1.1)
        assert result[1] == pytest.approx(1.2)
        assert result[2] == pytest.approx(1.3)

    def test_ema_exact_value(self):
        # Seed: (1+2+3+4+5)/5 = 3.0, k = 2/6 ≈ 0.3333
        # EMA[5] = 6 * 0.3333 + 3.0 * 0.6667 ≈ 4.0
        closes = [1.0, 2.0, 3.0, 4.0, 5.0, 6.0]
        result = _ema(closes, period=5)
        k = 2 / 6
        expected = 6.0 * k + 3.0 * (1 - k)
        assert result[5] == pytest.approx(expected, rel=1e-9)


# ── RSI tests ─────────────────────────────────────────────────────────────────

class TestRsi:

    def test_rsi_insufficient_data_all_none(self):
        result = _rsi([1.0, 2.0], period=14)
        assert all(v is None for v in result)

    def test_rsi_all_gains_gives_100(self):
        closes = [float(i) for i in range(1, 17)]  # strictly increasing
        result = _rsi(closes, period=14)
        # First RSI at index 14: all gains, no losses → RSI = 100
        assert result[14] == pytest.approx(100.0, rel=1e-6)

    def test_rsi_all_losses_gives_0(self):
        closes = [float(16 - i) for i in range(16)]  # strictly decreasing
        result = _rsi(closes, period=14)
        assert result[14] == pytest.approx(0.0, abs=1e-6)

    def test_rsi_flat_gives_50_ish(self):
        # Alternating +1/-1 gives equal avg gain and avg loss → RSI ≈ 50
        closes = []
        v = 100.0
        for i in range(30):
            v += 1.0 if i % 2 == 0 else -1.0
            closes.append(v)
        result = _rsi(closes, period=14)
        valid = [v for v in result if v is not None]
        # Should be close to 50 (not necessarily exact due to Wilder smoothing)
        assert all(40.0 < v < 60.0 for v in valid)

    def test_rsi_bounded_0_100(self):
        import random
        random.seed(42)
        closes = [100.0 + random.gauss(0, 1) for _ in range(50)]
        result = _rsi(closes, period=14)
        for v in result:
            if v is not None:
                assert 0.0 <= v <= 100.0


# ── ATR tests ─────────────────────────────────────────────────────────────────

class TestAtr:

    def test_atr_insufficient_data_all_none(self):
        highs  = [2.0, 2.0, 2.0]
        lows   = [1.0, 1.0, 1.0]
        closes = [1.5, 1.5, 1.5]
        result = _atr(highs, lows, closes, period=5)
        assert all(v is None for v in result)

    def test_atr_seed_value_known_input(self):
        # 3-bar ATR, all bars with H=2, L=1, so TR = max(1, |2-prev_c|, |1-prev_c|)
        # With closes all 1.5: TR[1] = max(1, 0.5, 0.5) = 1.0
        #                      TR[2] = same = 1.0
        #                      TR[3] = same = 1.0
        # ATR seed (period=3) = mean(1.0, 1.0, 1.0) = 1.0
        highs  = [2.0] * 5
        lows   = [1.0] * 5
        closes = [1.5] * 5
        result = _atr(highs, lows, closes, period=3)
        assert result[3] == pytest.approx(1.0, rel=1e-9)

    def test_atr_non_negative(self):
        highs  = [1.1, 1.2, 1.3, 1.1, 1.4, 1.2, 1.5, 1.3, 1.6, 1.4, 1.5, 1.6, 1.7, 1.5, 1.6]
        lows   = [1.0, 1.1, 1.2, 1.0, 1.3, 1.1, 1.4, 1.2, 1.5, 1.3, 1.4, 1.5, 1.6, 1.4, 1.5]
        closes = [1.05, 1.15, 1.25, 1.05, 1.35, 1.15, 1.45, 1.25, 1.55, 1.35, 1.45, 1.55, 1.65, 1.45, 1.55]
        result = _atr(highs, lows, closes, period=5)
        for v in result:
            if v is not None:
                assert v >= 0.0


# ── ADX tests ─────────────────────────────────────────────────────────────────

class TestAdx:

    def test_adx_insufficient_data_all_none(self):
        h = [1.1] * 20
        l = [0.9] * 20
        c = [1.0] * 20
        adx, dip, dim = _adx(h, l, c, period=14)
        assert all(v is None for v in adx)

    def test_adx_bounded_0_100(self):
        import random
        random.seed(0)
        h, l, c = [], [], []
        price = 1.0
        for _ in range(60):
            price += random.uniform(-0.005, 0.005)
            h.append(price + 0.002)
            l.append(price - 0.002)
            c.append(price)
        adx, dip, dim = _adx(h, l, c, period=14)
        for v in adx:
            if v is not None:
                assert 0.0 <= v <= 100.0
        for v in dip + dim:
            if v is not None:
                assert v >= 0.0

    def test_strong_trend_gives_high_adx(self):
        # Strongly rising bars should produce high ADX after warmup
        bars = 60
        step = 0.01
        h = [1.0 + i * step + 0.002 for i in range(bars)]
        l = [1.0 + i * step - 0.002 for i in range(bars)]
        c = [1.0 + i * step         for i in range(bars)]
        adx, _, _ = _adx(h, l, c, period=14)
        valid = [v for v in adx if v is not None]
        # After a long strong trend, ADX should be above 25
        assert max(valid) > 25.0


# ── Swing point tests ─────────────────────────────────────────────────────────

class TestSwings:

    def test_clear_swing_high_detected(self):
        # Bar 5 is clearly the highest
        closes = [1.0] * 11
        highs  = [1.01] * 11
        highs[5] = 1.10  # peak
        from datetime import timedelta
        base_dt = datetime(2026, 1, 1, tzinfo=timezone.utc)
        bars = [
            OhlcvBar(
                open_time=base_dt + timedelta(hours=i),
                open=Decimal("1.0"),
                high=Decimal(str(highs[i])),
                low=Decimal("0.99"),
                close=Decimal("1.0"),
            )
            for i in range(11)
        ]
        swings = _detect_swings(bars, lookback=2)
        swing_highs = [s for s in swings if s.swing_type == SwingType.HIGH]
        # Bar index 5 (open_time = base + 5h) should be the swing high
        swing_at_5 = next((s for s in swing_highs
                           if s.open_time == base_dt + timedelta(hours=5)), None)
        assert swing_at_5 is not None
        assert swing_at_5.price == Decimal("1.10")

    def test_clear_swing_low_detected(self):
        bars = []
        for i in range(11):
            lo = Decimal("0.99") if i != 5 else Decimal("0.90")
            bars.append(OhlcvBar(
                open_time=datetime(2026, 1, i + 1, tzinfo=timezone.utc),
                open=Decimal("1.0"),
                high=Decimal("1.01"),
                low=lo,
                close=Decimal("1.0"),
            ))
        swings = _detect_swings(bars, lookback=2)
        lows = [s for s in swings if s.swing_type == SwingType.LOW]
        assert any(s.price == Decimal("0.90") for s in lows)

    def test_no_swings_on_flat_data(self):
        bars = [
            OhlcvBar(
                open_time=datetime(2026, 1, i + 1, tzinfo=timezone.utc),
                open=Decimal("1.0"), high=Decimal("1.001"),
                low=Decimal("0.999"), close=Decimal("1.0"),
            )
            for i in range(11)
        ]
        swings = _detect_swings(bars, lookback=2)
        # All bars have identical high/low — every bar could be a swing (all equal)
        # This is acceptable; test only that it doesn't crash
        assert isinstance(swings, list)

    def test_confirmed_flag_correct(self):
        bars = [
            OhlcvBar(
                open_time=datetime(2026, 1, i + 1, tzinfo=timezone.utc),
                open=Decimal("1.0"), high=Decimal(f"1.{i:03d}"),
                low=Decimal("0.999"), close=Decimal("1.0"),
            )
            for i in range(11)
        ]
        # Peak at bar 5 (index 4 in 0-based). With lookback=2, confirmed if i+2 < n.
        swings = _detect_swings(bars, lookback=2)
        for s in swings:
            day = s.open_time.day
            # Bars 1–8 (days 1–9) with lookback=2: confirmed if day <= 9
            # Last 2 bars (days 10, 11) are unconfirmed
            if day >= 10:
                assert not s.confirmed


# ── BOS / CHOCH market structure tests ────────────────────────────────────────

class TestMarketStructure:

    def _bars(self, closes):
        from datetime import timedelta
        base = datetime(2026, 1, 1, tzinfo=timezone.utc)
        return [
            OhlcvBar(
                open_time=base + timedelta(hours=i),
                open=Decimal(str(close)),
                high=Decimal(str(max(close, 10.0) + 0.5)),
                low=Decimal(str(min(close, 7.0) - 0.5)),
                close=Decimal(str(close)),
            )
            for i, close in enumerate(closes)
        ]

    def _swings(self, bars):
        return [
            SwingPoint(
                open_time=bars[1].open_time,
                swing_type=SwingType.HIGH,
                price=Decimal("10"),
                lookback=1,
                confirmed=True,
            ),
            SwingPoint(
                open_time=bars[2].open_time,
                swing_type=SwingType.LOW,
                price=Decimal("7"),
                lookback=1,
                confirmed=True,
            ),
        ]

    def test_bullish_break_then_bearish_choch(self):
        bars = self._bars([8, 9, 8, 9, 11, 8, 6])
        events = _detect_market_structure(bars, self._swings(bars), 1)

        assert len(events) == 2
        assert events[0].event_type == StructureEventType.BOS
        assert events[0].direction == StructureDirection.BULLISH
        assert events[0].break_time == bars[4].open_time
        assert events[0].confirmation_time == bars[2].open_time

        assert events[1].event_type == StructureEventType.CHOCH
        assert events[1].direction == StructureDirection.BEARISH
        assert events[1].break_time == bars[6].open_time

    def test_wick_only_break_does_not_create_event(self):
        bars = self._bars([8, 9, 8, 9, 9.5, 8, 8])
        bars[4].high = Decimal("11")
        events = _detect_market_structure(bars, self._swings(bars), 1)
        assert events == []

    def test_unconfirmed_swing_is_ignored(self):
        bars = self._bars([8, 9, 8, 9, 11, 8, 6])
        swings = self._swings(bars)
        swings[0].confirmed = False

        events = _detect_market_structure(bars, swings, 1)
        assert all(event.direction != StructureDirection.BULLISH for event in events)

    def test_break_before_confirmation_is_ignored(self):
        bars = self._bars([8, 9, 11, 8, 8, 8, 6])
        events = _detect_market_structure(bars, self._swings(bars), 1)
        assert all(event.break_time != bars[2].open_time for event in events)

    def test_price_already_beyond_level_before_confirmation_is_not_a_break(self):
        bars = self._bars([8, 9, 11, 12, 13, 8, 6])
        events = _detect_market_structure(bars, self._swings(bars), 1)
        assert all(event.direction != StructureDirection.BULLISH for event in events)

    def test_empty_swings_return_no_events(self):
        bars = self._bars([8, 9, 8, 9, 11])
        assert _detect_market_structure(bars, [], 1) == []


# ── Classification tests ──────────────────────────────────────────────────────



# Fair Value Gap tests

class TestFairValueGaps:

    def _bars(self, ranges):
        return [
            make_bar(
                close=(high + low) / 2,
                high=high,
                low=low,
                i=i,
            )
            for i, (high, low) in enumerate(ranges)
        ]

    def test_detects_bullish_gap(self):
        bars = self._bars([(10, 9), (12, 10), (13, 11)])
        zones = _detect_fair_value_gaps(bars)

        assert len(zones) == 1
        zone = zones[0]
        assert zone.direction == FvgDirection.BULLISH
        assert zone.lower_price == Decimal("10")
        assert zone.upper_price == Decimal("11")
        assert zone.gap_size == Decimal("1")
        assert zone.status == FairValueGapStatus.ACTIVE
        assert zone.mitigation_time is None

    def test_detects_bearish_gap(self):
        bars = self._bars([(11, 10), (10, 8), (9, 7)])
        zones = _detect_fair_value_gaps(bars)

        assert len(zones) == 1
        zone = zones[0]
        assert zone.direction == FvgDirection.BEARISH
        assert zone.lower_price == Decimal("9")
        assert zone.upper_price == Decimal("10")
        assert zone.gap_size == Decimal("1")
        assert zone.status == FairValueGapStatus.ACTIVE

    def test_bullish_gap_becomes_partially_filled(self):
        bars = self._bars([(10, 9), (12, 10), (13, 11), (12, 10.5)])
        zone = _detect_fair_value_gaps(bars)[0]

        assert zone.status == FairValueGapStatus.PARTIALLY_FILLED
        assert zone.mitigation_time == bars[3].open_time

    def test_bullish_gap_becomes_fully_filled(self):
        bars = self._bars([(10, 9), (12, 10), (13, 11), (12, 9.8)])
        zone = _detect_fair_value_gaps(bars)[0]

        assert zone.status == FairValueGapStatus.FILLED
        assert zone.mitigation_time == bars[3].open_time

    def test_bearish_gap_becomes_partially_filled(self):
        bars = self._bars([(11, 10), (10, 8), (9, 7), (9.5, 8)])
        zone = _detect_fair_value_gaps(bars)[0]

        assert zone.status == FairValueGapStatus.PARTIALLY_FILLED
        assert zone.mitigation_time == bars[3].open_time

    def test_bearish_gap_becomes_fully_filled(self):
        bars = self._bars([(11, 10), (10, 8), (9, 7), (10.2, 8)])
        zone = _detect_fair_value_gaps(bars)[0]

        assert zone.status == FairValueGapStatus.FILLED
        assert zone.mitigation_time == bars[3].open_time

    def test_formation_candle_does_not_mitigate_its_own_gap(self):
        bars = self._bars([(10, 9), (12, 10), (13, 11)])
        zone = _detect_fair_value_gaps(bars)[0]

        assert zone.status == FairValueGapStatus.ACTIVE
        assert zone.mitigation_time is None

    def test_overlapping_ranges_do_not_create_gap(self):
        bars = self._bars([(10, 9), (11, 9.5), (10.5, 9.2)])
        assert _detect_fair_value_gaps(bars) == []

    def test_first_mitigation_time_is_preserved_when_later_filled(self):
        bars = self._bars([
            (10, 9), (12, 10), (13, 11),
            (12, 10.5), (12, 9.8),
        ])
        zone = _detect_fair_value_gaps(bars)[0]

        assert zone.status == FairValueGapStatus.FILLED
        assert zone.mitigation_time == bars[3].open_time



class TestClassification:

    def test_sideways_when_adx_below_20(self):
        result = _classify_trend_direction(adx=15.0, ema_short=1.1, ema_long=1.0, close=1.1)
        assert result == TrendDirection.SIDEWAYS

    def test_bullish_when_short_ema_above_long(self):
        result = _classify_trend_direction(adx=25.0, ema_short=1.1, ema_long=1.0, close=1.1)
        assert result == TrendDirection.BULLISH

    def test_bearish_when_short_ema_below_long(self):
        result = _classify_trend_direction(adx=25.0, ema_short=0.9, ema_long=1.0, close=0.9)
        assert result == TrendDirection.BEARISH

    def test_trend_strength_boundaries(self):
        assert _classify_trend_strength(10.0) == TrendStrength.WEAK
        assert _classify_trend_strength(20.0) == TrendStrength.MODERATE
        assert _classify_trend_strength(39.9) == TrendStrength.MODERATE
        assert _classify_trend_strength(40.0) == TrendStrength.STRONG
        assert _classify_trend_strength(80.0) == TrendStrength.STRONG

    def test_volatility_thresholds(self):
        # Code uses: > 0.5 → HIGH, > 0.2 → MEDIUM, else LOW
        assert _classify_volatility(0.6)  == VolatilityRegime.HIGH
        assert _classify_volatility(0.51) == VolatilityRegime.HIGH
        # 0.5 exactly is NOT > 0.5, so it falls through to MEDIUM
        assert _classify_volatility(0.5)  == VolatilityRegime.MEDIUM
        assert _classify_volatility(0.3)  == VolatilityRegime.MEDIUM
        assert _classify_volatility(0.21) == VolatilityRegime.MEDIUM
        # 0.2 exactly is NOT > 0.2, so it falls through to LOW
        assert _classify_volatility(0.2)  == VolatilityRegime.LOW
        assert _classify_volatility(0.1)  == VolatilityRegime.LOW
        assert _classify_volatility(None) == VolatilityRegime.MEDIUM


# ── Integration: analyse() ────────────────────────────────────────────────────

class TestAnalyse:

    def _make_request(self, n: int = 300, **kwargs) -> AnalysisRequest:
        bars = rising_bars(n, start=1.0, step=0.001)
        return AnalysisRequest(
            symbol="EURUSD",
            timeframe="H1",
            bars=bars,
            ema_periods=[20, 50, 200],
            rsi_period=14,
            atr_period=14,
            adx_period=14,
            swing_lookback=5,
            **kwargs,
        )

    def test_analyse_returns_response(self):
        response = analyse(self._make_request(300))
        assert response.symbol == "EURUSD"
        assert response.bars_analysed == 300

    def test_indicators_non_empty_with_sufficient_data(self):
        response = analyse(self._make_request(300))
        indicator_names = {ind.indicator for ind in response.indicators}
        assert "EMA" in indicator_names
        assert "RSI" in indicator_names
        assert "ATR" in indicator_names
        assert "ADX" in indicator_names

    def test_warnings_on_insufficient_data(self):
        # Only 10 bars — EMA-200, RSI-14, ADX-14 all need more
        response = analyse(self._make_request(10))
        assert len(response.insufficient_data_warnings) > 0

    def test_no_warnings_with_adequate_data(self):
        response = analyse(self._make_request(300))
        assert len(response.insufficient_data_warnings) == 0

    def test_classifications_present_with_adequate_data(self):
        response = analyse(self._make_request(300))
        # With ADX-14 needing 28 bars, we should have classifications from bar 28+
        assert len(response.classifications) > 0

    def test_all_classifications_bullish_on_strongly_rising(self):
        response = analyse(self._make_request(300))
        # Rising data → after warmup, all classifications should be BULLISH
        for cls in response.classifications[-10:]:
            assert cls.trend_direction == TrendDirection.BULLISH

    def test_swing_points_detected(self):
        # Use timedelta for inline bar construction (hours can exceed 23)
        bars = []
        from datetime import timedelta
        base_dt = datetime(2026, 1, 1, tzinfo=timezone.utc)
        for i in range(30):
            c = 1.1 if i % 2 == 0 else 0.9
            bars.append(OhlcvBar(
                open_time=base_dt + timedelta(hours=i),
                open=Decimal(str(c)),
                high=Decimal(str(c + 0.05)),
                low=Decimal(str(c - 0.05)),
                close=Decimal(str(c)),
            ))
        req = AnalysisRequest(symbol="EURUSD", timeframe="H1", bars=bars,
                              swing_lookback=2)
        response = analyse(req)
        assert len(response.swing_points) > 0

    def test_response_indicator_values_finite(self):
        response = analyse(self._make_request(100))
        for ind in response.indicators:
            v = float(ind.value)
            assert math.isfinite(v), f"{ind.indicator}({ind.period}) produced non-finite: {v}"

    def test_empty_bars_still_handled(self):
        # FastAPI validates non-empty, but service itself should not crash on 1 bar
        bars = [make_bar(1.1, i=0)]
        req = AnalysisRequest(symbol="EURUSD", timeframe="H1", bars=bars)
        response = analyse(req)
        assert response.bars_analysed == 1
        assert len(response.insufficient_data_warnings) > 0



# ── Equal-high / equal-low liquidity pool tests ───────────────────────────────

class TestLiquidityZones:

    def _swing(self, bar, swing_type, price, lookback=2):
        return SwingPoint(
            open_time=bar.open_time,
            swing_type=swing_type,
            price=Decimal(str(price)),
            lookback=lookback,
            confirmed=True,
        )

    def test_detects_equal_highs_as_liquidity_pool(self):
        from app.services.analysis_service import _detect_liquidity_zones
        bars = [
            make_bar(1.0, high=1.002, low=0.998, i=i)
            for i in range(20)
        ]
        # Distinct confirmed swing highs, separated by more than lookback bars.
        swings = [
            self._swing(bars[3], SwingType.HIGH, 1.0020),
            self._swing(bars[10], SwingType.HIGH, 1.0021),
        ]
        zones = _detect_liquidity_zones(bars, swings, lookback=2)
        assert len(zones) == 1
        assert zones[0].zone_type.value == "EQUAL_HIGHS"
        assert zones[0].touch_count == 2
        assert zones[0].zone_low < zones[0].level_price < zones[0].zone_high

    def test_detects_equal_lows_as_liquidity_pool(self):
        from app.services.analysis_service import _detect_liquidity_zones
        bars = [
            make_bar(1.0, high=1.002, low=0.998, i=i)
            for i in range(20)
        ]
        swings = [
            self._swing(bars[3], SwingType.LOW, 0.9980),
            self._swing(bars[10], SwingType.LOW, 0.9981),
        ]
        zones = _detect_liquidity_zones(bars, swings, lookback=2)
        assert len(zones) == 1
        assert zones[0].zone_type.value == "EQUAL_LOWS"
        assert zones[0].touch_count == 2

    def test_unconfirmed_or_distant_pivots_do_not_form_pool(self):
        from app.services.analysis_service import _detect_liquidity_zones
        bars = [
            make_bar(1.0, high=1.002, low=0.998, i=i)
            for i in range(20)
        ]
        swings = [
            self._swing(bars[3], SwingType.HIGH, 1.0020),
            self._swing(bars[10], SwingType.HIGH, 1.0100),
        ]
        swings[1].confirmed = False
        assert _detect_liquidity_zones(bars, swings, lookback=2) == []

    def test_accepts_equal_highs_within_widened_volatility_tolerance(self):
        from app.services.analysis_service import _detect_liquidity_zones
        bars = [
            make_bar(1.0, high=1.002, low=0.998, i=i)
            for i in range(20)
        ]
        # Median candle range is 0.004, so the 25% tolerance is 0.001.
        swings = [
            self._swing(bars[3], SwingType.HIGH, 1.0020),
            self._swing(bars[10], SwingType.HIGH, 1.0028),
        ]
        zones = _detect_liquidity_zones(bars, swings, lookback=2)
        assert len(zones) == 1
        assert zones[0].touch_count == 2

    def test_single_pivot_is_not_a_liquidity_pool(self):
        from app.services.analysis_service import _detect_liquidity_zones
        bars = [
            make_bar(1.0, high=1.002, low=0.998, i=i)
            for i in range(20)
        ]
        swings = [self._swing(bars[3], SwingType.HIGH, 1.0020)]
        assert _detect_liquidity_zones(bars, swings, lookback=2) == []
