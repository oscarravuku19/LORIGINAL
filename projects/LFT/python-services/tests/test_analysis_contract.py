"""
Contract tests for the Java → Python analysis request/response format.

These tests verify that the exact JSON structure Java produces is accepted
by the Pydantic AnalysisRequest model, and that the response structure
matches what Java's PythonAnalysisResponse expects.

They do NOT require a running server or MT5 connection.
"""
from __future__ import annotations

import json
from datetime import datetime, timezone
from decimal import Decimal

import pytest

from app.models.analysis import AnalysisRequest, AnalysisResponse, OhlcvBar
from app.services.analysis_service import analyse


# ── Helpers ───────────────────────────────────────────────────────────────────

def java_iso_timestamp(year: int, month: int, day: int, hour: int = 0) -> str:
    """Format Java produces with write-dates-as-timestamps=false: ISO-8601 UTC."""
    return f"{year:04d}-{month:02d}-{day:02d}T{hour:02d}:00:00Z"


def build_java_payload(n_bars: int = 50) -> dict:
    """
    Build the exact JSON dict that Java's AnalyticsClient serialises.

    Java sends:
    {
      "symbol":        "EURUSD",
      "timeframe":     "H1",
      "bars":          [{"open_time": "<ISO-Z>", "open": "1.08500", ...}, ...],
      "ema_periods":   [20, 50, 200],
      "rsi_period":    14,
      "atr_period":    14,
      "adx_period":    14,
      "swing_lookback": 5
    }
    open_time is an ISO-8601 string because spring.jackson.serialization.write-dates-as-timestamps=false.
    Prices are serialised from BigDecimal as strings like "1.08500000".
    """
    from datetime import timedelta
    base = datetime(2026, 11, 1, 0, 0, tzinfo=timezone.utc)
    bars = []
    price = 1.08500
    for i in range(n_bars):
        ts = (base + timedelta(hours=i)).strftime("%Y-%m-%dT%H:%M:%SZ")
        price += 0.0001 * (1 if i % 3 != 0 else -2)
        h = price + 0.0005
        l = price - 0.0005
        bars.append({
            "open_time": ts,
            "open": f"{price:.8f}",
            "high": f"{h:.8f}",
            "low":  f"{l:.8f}",
            "close": f"{price + 0.00005:.8f}",
            "tick_volume": 100 + i,
        })

    return {
        "symbol": "EURUSD",
        "timeframe": "H1",
        "bars": bars,
        "ema_periods": [20, 50, 200],
        "rsi_period": 14,
        "atr_period": 14,
        "adx_period": 14,
        "swing_lookback": 5,
    }


# ── Contract tests ────────────────────────────────────────────────────────────

class TestJavaToPythonContract:

    def test_iso_timestamp_string_accepted_by_pydantic(self):
        """
        Java sends open_time as an ISO-8601 UTC string (e.g. "2026-11-01T00:00:00Z")
        when spring.jackson.serialization.write-dates-as-timestamps=false.
        Pydantic must accept this.
        """
        payload = build_java_payload(50)
        # Must not raise
        req = AnalysisRequest.model_validate(payload)
        assert req.symbol == "EURUSD"
        assert req.timeframe == "H1"
        assert len(req.bars) == 50

    def test_string_prices_accepted_by_pydantic(self):
        """
        Java serialises BigDecimal as a string like "1.08500000".
        Pydantic's Decimal field must accept this.
        """
        payload = build_java_payload(30)
        req = AnalysisRequest.model_validate(payload)
        # All prices should parse to Decimal without error
        for bar in req.bars:
            assert isinstance(bar.open, Decimal)
            assert bar.open > 0

    def test_all_required_fields_present(self):
        """Verifies Java sends all fields Python requires."""
        payload = build_java_payload(30)
        required = {"symbol", "timeframe", "bars", "ema_periods",
                    "rsi_period", "atr_period", "adx_period", "swing_lookback"}
        assert required.issubset(set(payload.keys()))

    def test_indicator_period_constraints_satisfied(self):
        """
        Python's AnalysisRequest has: rsi_period ge=2, atr_period ge=1,
        adx_period ge=2, swing_lookback ge=2.
        Java's defaults (all 14 or 5) must satisfy these.
        """
        payload = build_java_payload(30)
        req = AnalysisRequest.model_validate(payload)
        assert req.rsi_period >= 2
        assert req.atr_period >= 1
        assert req.adx_period >= 2
        assert req.swing_lookback >= 2

    def test_bars_min_length_one_enforced(self):
        """Python requires at least 1 bar (Field(min_length=1))."""
        payload = build_java_payload(1)
        req = AnalysisRequest.model_validate(payload)
        assert len(req.bars) == 1

    def test_empty_bars_rejected(self):
        """Python rejects an empty bars array."""
        payload = build_java_payload(1)
        payload["bars"] = []
        with pytest.raises(Exception):  # ValidationError
            AnalysisRequest.model_validate(payload)

    def test_full_roundtrip_produces_valid_response_structure(self):
        """
        Simulate the full Java→Python call: validate the payload, run analysis,
        and verify the response has all fields Java's PythonAnalysisResponse expects.
        """
        payload = build_java_payload(100)
        req = AnalysisRequest.model_validate(payload)
        resp = analyse(req)

        # Fields Java's PythonAnalysisResponse record expects (all @JsonProperty mapped):
        resp_dict = resp.model_dump()
        assert "symbol"          in resp_dict
        assert "timeframe"       in resp_dict
        assert "bars_analysed"   in resp_dict
        assert "indicators"      in resp_dict
        assert "swing_points"    in resp_dict
        assert "structure_events" in resp_dict
        assert "sr_levels"       in resp_dict
        assert "classifications" in resp_dict
        assert "insufficient_data_warnings" in resp_dict

        assert resp.symbol    == "EURUSD"
        assert resp.timeframe == "H1"
        assert resp.bars_analysed == 100

    def test_indicator_response_has_expected_fields(self):
        """Each IndicatorPoint must have open_time, indicator, period, value."""
        payload = build_java_payload(100)
        req = AnalysisRequest.model_validate(payload)
        resp = analyse(req)
        for pt in resp.indicators:
            d = pt.model_dump()
            assert "open_time"  in d
            assert "indicator"  in d
            assert "period"     in d
            assert "value"      in d

    def test_classification_response_has_expected_fields(self):
        """Each MarketClassification must have all fields Java maps."""
        payload = build_java_payload(100)
        req = AnalysisRequest.model_validate(payload)
        resp = analyse(req)
        for cls in resp.classifications:
            d = cls.model_dump()
            assert "open_time"         in d
            assert "trend_direction"   in d
            assert "trend_strength"    in d
            assert "volatility_regime" in d

    def test_swing_point_response_has_expected_fields(self):
        """Each SwingPoint must have all fields Java maps."""
        payload = build_java_payload(100)
        req = AnalysisRequest.model_validate(payload)
        resp = analyse(req)
        for sp in resp.swing_points:
            d = sp.model_dump()
            assert "open_time"  in d
            assert "swing_type" in d
            assert "price"      in d
            assert "lookback"   in d
            assert "confirmed"  in d

    def test_sr_level_response_has_expected_fields(self):
        """Each SupportResistanceLevel must have all fields Java maps."""
        payload = build_java_payload(100)
        req = AnalysisRequest.model_validate(payload)
        resp = analyse(req)
        for lvl in resp.sr_levels:
            d = lvl.model_dump()
            assert "level_type"      in d
            assert "price_zone_low"  in d
            assert "price_zone_high" in d
            assert "touch_count"     in d
            assert "first_seen_at"   in d
            assert "last_seen_at"    in d

    def test_numeric_timestamp_also_accepted(self):
        """
        Pydantic also accepts Unix epoch integers for datetime fields.
        This covers the case where write-dates-as-timestamps=true is used.
        """
        from datetime import timedelta
        base = datetime(2026, 11, 1, tzinfo=timezone.utc)
        bars = []
        price = 1.085
        for i in range(30):
            ts = int((base + timedelta(hours=i)).timestamp())
            bars.append({
                "open_time": ts,
                "open": price, "high": price + 0.001,
                "low": price - 0.001, "close": price,
                "tick_volume": 50,
            })
            price += 0.0001

        payload = {
            "symbol": "EURUSD", "timeframe": "H1", "bars": bars,
            "ema_periods": [20], "rsi_period": 14,
            "atr_period": 14, "adx_period": 14, "swing_lookback": 5,
        }
        req = AnalysisRequest.model_validate(payload)
        assert len(req.bars) == 30
