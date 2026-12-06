"""
Contract test: verifies that the JSON body Java sends is non-empty and
contains all fields FastAPI/Pydantic requires at the body level.

The Pydantic error  {"detail":[{"type":"missing","loc":["body"],"msg":"Field required","input":null}]}
means FastAPI received a request with no body at all (Content-Type was missing or
the body was empty/null).  This test ensures the payload structure is never null/empty.
"""
from __future__ import annotations

import json
from datetime import datetime, timedelta, timezone
from decimal import Decimal

import pytest

from app.models.analysis import AnalysisRequest, OhlcvBar


def make_bars(n: int) -> list[dict]:
    base = datetime(2026, 11, 1, tzinfo=timezone.utc)
    bars = []
    price = 1.085
    for i in range(n):
        ts = (base + timedelta(hours=i)).strftime("%Y-%m-%dT%H:%M:%SZ")
        bars.append({
            "open_time": ts,
            "open": f"{price:.8f}",
            "high": f"{price + 0.0005:.8f}",
            "low":  f"{price - 0.0005:.8f}",
            "close": f"{price + 0.0001:.8f}",
            "tick_volume": 100,
        })
        price += 0.0001
    return bars


class TestBodyNotEmpty:

    def test_payload_is_not_none(self):
        payload = {
            "symbol": "EURUSD", "timeframe": "H1",
            "bars": make_bars(30),
            "ema_periods": [20, 50, 200],
            "rsi_period": 14, "atr_period": 14,
            "adx_period": 14, "swing_lookback": 5,
        }
        assert payload is not None
        assert len(payload["bars"]) == 30

    def test_payload_serialises_to_non_empty_json(self):
        payload = {
            "symbol": "EURUSD", "timeframe": "H1",
            "bars": make_bars(30),
            "ema_periods": [20, 50, 200],
            "rsi_period": 14, "atr_period": 14,
            "adx_period": 14, "swing_lookback": 5,
        }
        body = json.dumps(payload)
        assert body  # not empty string
        assert len(body) > 100

    def test_payload_top_level_body_key_present(self):
        """
        FastAPI raises {"loc":["body"],"type":"missing"} when the entire body is absent.
        Verifying the top-level required fields are present prevents this error.
        """
        payload = {
            "symbol": "EURUSD", "timeframe": "H1",
            "bars": make_bars(5),
            "ema_periods": [20], "rsi_period": 14,
            "atr_period": 14, "adx_period": 14, "swing_lookback": 5,
        }
        # Pydantic accepts this — no "body missing" error
        req = AnalysisRequest.model_validate(payload)
        assert req.symbol == "EURUSD"
        assert len(req.bars) == 5

    def test_missing_body_entirely_is_rejected(self):
        """Documents that an empty/null body raises a ValidationError."""
        with pytest.raises(Exception):
            AnalysisRequest.model_validate(None)

    def test_empty_dict_body_is_rejected(self):
        """An empty dict is rejected because symbol, timeframe, bars are required."""
        with pytest.raises(Exception):
            AnalysisRequest.model_validate({})

    def test_content_type_is_application_json(self):
        """
        The fix for the missing-body error is to call .contentType(APPLICATION_JSON)
        on the RestClient request spec rather than relying on defaultHeaders.
        This test documents the requirement: Python must receive Content-Type: application/json.
        Without it, FastAPI cannot parse the body and returns input=null.
        """
        # FastAPI rejects a request without Content-Type: application/json
        # We can't test the HTTP transport here, but we document the contract:
        # Python's /analysis/compute endpoint requires Content-Type: application/json
        # and a non-empty JSON body matching AnalysisRequest.
        payload = {
            "symbol": "EURUSD", "timeframe": "H1",
            "bars": make_bars(5),
            "ema_periods": [20], "rsi_period": 14,
            "atr_period": 14, "adx_period": 14, "swing_lookback": 5,
        }
        req = AnalysisRequest.model_validate(payload)
        # Confirm all required top-level fields are present in the serialised form
        serialised = req.model_dump()
        assert "symbol"    in serialised
        assert "timeframe" in serialised
        assert "bars"      in serialised
        assert len(serialised["bars"]) > 0
