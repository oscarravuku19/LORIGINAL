"""Historical MT5 bid/ask tick diagnostics are read-only and summarize actual quote spreads."""
from datetime import datetime, timezone
from types import SimpleNamespace

import numpy as np
import pytest

from app.mt5 import connection as connection_module
from app.mt5.connection import Mt5ConnectionManager


START = 1790208000
END = START + 3600


def _ticks():
    return np.array([
        (START, START * 1000, 1.10000, 1.10010),
        (START + 10, (START + 10) * 1000, 1.10000, 1.10000),
        (START + 20, (START + 20) * 1000, 1.10000, 1.10030),
        (START + 30, (START + 30) * 1000, 0.0, 1.10010),
        (START + 40, (START + 40) * 1000, 1.10020, 1.10010),
        (END, END * 1000, 1.10000, 1.10010),  # exclusive upper bound
    ], dtype=[
        ("time", "i8"), ("time_msc", "i8"),
        ("bid", "f8"), ("ask", "f8"),
    ])


def _manager(monkeypatch, ticks):
    calls = {}
    fake_mt5 = SimpleNamespace(
        COPY_TICKS_ALL=0,
        symbol_select=lambda symbol, selected: True,
        symbol_info=lambda symbol: SimpleNamespace(point=0.00001, digits=5),
        copy_ticks_range=lambda symbol, start, end, flags: (
            calls.update(symbol=symbol, start=start, end=end, flags=flags) or ticks
        ),
        last_error=lambda: (1, "no error"),
        initialize=lambda **kwargs: pytest.fail("diagnostics must never initialize MT5"),
    )
    monkeypatch.setattr(connection_module, "mt5", fake_mt5)
    monkeypatch.setattr(connection_module, "MT5_AVAILABLE", True)
    manager = Mt5ConnectionManager()
    manager._initialized = True
    return manager, calls


def test_historical_tick_diagnostics_calculate_spread_distribution(monkeypatch):
    manager, calls = _manager(monkeypatch, _ticks())
    result = manager.get_historical_ticks_diagnostics("EURUSDm", START, END)

    assert result["source"] == "MT5.copy_ticks_range"
    assert result["read_only"] is True
    assert result["raw_record_count"] == 6
    assert result["in_window_tick_count"] == 5
    assert result["valid_quote_count"] == 3
    assert result["missing_or_nonpositive_quote_count"] == 1
    assert result["crossed_quote_count"] == 1
    assert result["zero_spread_count"] == 1
    assert result["positive_spread_count"] == 2
    assert result["spread_min"] == 0
    assert result["spread_median"] == 10
    assert result["spread_average"] == 13.333
    assert result["spread_p95"] == 30
    assert result["spread_max"] == 30
    assert calls["start"] == datetime.fromtimestamp(START, tz=timezone.utc)
    assert calls["end"] == datetime.fromtimestamp(END, tz=timezone.utc)
    assert calls["flags"] == 0


def test_historical_tick_diagnostics_fail_closed_without_existing_connection(monkeypatch):
    monkeypatch.setattr(connection_module, "MT5_AVAILABLE", True)
    manager = Mt5ConnectionManager()
    with pytest.raises(RuntimeError, match="not initialized"):
        manager.get_historical_ticks_diagnostics("EURUSDm", START, END)


def test_historical_tick_diagnostics_reject_invalid_or_oversized_windows(monkeypatch):
    manager, _ = _manager(monkeypatch, _ticks())
    with pytest.raises(ValueError):
        manager.get_historical_ticks_diagnostics("EURUSDm", END, START)
    with pytest.raises(ValueError, match="7 days"):
        manager.get_historical_ticks_diagnostics("EURUSDm", START, START + 8 * 86400)


def test_historical_tick_diagnostics_reject_missing_required_fields(monkeypatch):
    invalid = np.array([(START, 1.1)], dtype=[("time", "i8"), ("bid", "f8")])
    manager, _ = _manager(monkeypatch, invalid)
    with pytest.raises(RuntimeError, match="missing"):
        manager.get_historical_ticks_diagnostics("EURUSDm", START, END)
