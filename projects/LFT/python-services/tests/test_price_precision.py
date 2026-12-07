"""B6 regression: MT5 prices are rounded to the instrument's digits (no float noise, trailing zeros kept).

Input doubles are the values observed from the live MetaQuotes-Demo terminal on 2026-12-07.
"""
from __future__ import annotations

from decimal import Decimal
from types import SimpleNamespace

import pytest

from app.services import candle_service as cs
from app.services.candle_service import CandleService, mt5_price, spread_in_points


@pytest.mark.parametrize(
    ("value", "digits", "expected"),
    [
        (1.0830899999999999, 5, "1.08309"),  # EURUSD, live float noise
        (1.083, 5, "1.08300"),               # EURUSD, trailing zeros preserved
        (160.75, 3, "160.750"),              # USDJPY
        (160.724, 3, "160.724"),
        (3766.2, 2, "3766.20"),              # XAUUSD
        (3766.35, 2, "3766.35"),
    ],
)
def test_mt5_price_quantizes_to_digits(value, digits, expected):
    assert str(mt5_price(value, digits)) == expected


def test_mt5_price_without_digits_keeps_legacy_behaviour():
    assert mt5_price(1.083, None) == Decimal("1.083")


@pytest.mark.parametrize(
    ("bid", "ask", "digits", "points"),
    [
        (1.0830899999999999, 1.08312, 5, 3),  # EURUSD; MT5 symbol_info.spread = 3
        (160.724, 160.729, 3, 5),            # USDJPY; MT5 spread = 5
        (160.75, 160.76, 3, 10),             # trailing-zero case that the UI used to read as 1
        (3766.2, 3766.35, 2, 15),            # XAUUSD; MT5 spread = 15
    ],
)
def test_spread_in_points(bid, ask, digits, points):
    assert spread_in_points(mt5_price(bid, digits), mt5_price(ask, digits), digits) == points


def test_spread_unknown_without_digits():
    assert spread_in_points(Decimal("1.1"), Decimal("1.2"), None) is None


class _FakeMt5:
    """Minimal read-only stand-in for the MetaTrader5 module (no trade functions)."""

    def __init__(self, digits: int, bid: float, ask: float):
        self._digits, self._bid, self._ask = digits, bid, ask

    def symbol_select(self, *_):
        return True

    def symbol_info(self, _):
        return SimpleNamespace(digits=self._digits)

    def symbol_info_tick(self, _):
        return SimpleNamespace(time=1796634516, bid=self._bid, ask=self._ask, last=0.0)

    def last_error(self):
        return (1, "Success")


class _Conn:
    def ensure_connected(self):
        return True


@pytest.mark.parametrize(
    ("symbol", "digits", "bid", "ask", "json_bid", "json_ask", "points"),
    [
        ("EURUSD", 5, 1.0830899999999999, 1.08312, "1.08309", "1.08312", 3),
        ("USDJPY", 3, 160.75, 160.755, "160.750", "160.755", 5),
        ("XAUUSD", 2, 3766.2, 3766.35, "3766.20", "3766.35", 15),
    ],
)
def test_latest_tick_json(monkeypatch, symbol, digits, bid, ask, json_bid, json_ask, points):
    monkeypatch.setattr(cs, "mt5", _FakeMt5(digits, bid, ask))
    monkeypatch.setattr(cs, "MT5_AVAILABLE", True)
    tick = CandleService(_Conn()).get_latest_tick(symbol)
    body = tick.model_dump(mode="json")
    assert body["bid"] == json_bid
    assert body["ask"] == json_ask
    assert body["spread_points"] == points
    assert body["digits"] == digits
    assert body["last"] is None
