"""Raw MT5 historical-rate diagnostics are read-only and preserve missing fields."""
from types import SimpleNamespace

import numpy as np
import pytest

from app.mt5 import connection as connection_module
from app.mt5.connection import Mt5ConnectionManager


def _rates(include_spread=True):
    fields = [("time", "i8"), ("tick_volume", "i8")]
    if include_spread:
        fields.append(("spread", "i8"))
    return np.array([(1790208000, 0, 0), (1790211600, 12, 7)], dtype=fields) if include_spread else np.array(
        [(1790208000, 0), (1790211600, 12)], dtype=fields
    )


def _manager(monkeypatch, rates):
    fake_mt5 = SimpleNamespace(
        symbol_select=lambda symbol, selected: True,
        copy_rates_range=lambda symbol, timeframe, start, end: rates,
        last_error=lambda: (1, "no error"),
        initialize=lambda **kwargs: pytest.fail("diagnostics must never initialize MT5"),
    )
    monkeypatch.setattr(connection_module, "mt5", fake_mt5)
    monkeypatch.setattr(connection_module, "MT5_AVAILABLE", True)
    manager = Mt5ConnectionManager()
    manager._initialized = True
    return manager


def test_raw_diagnostics_report_actual_zero_spreads_without_changing_them(monkeypatch):
    result = _manager(monkeypatch, _rates()).get_historical_rates_diagnostics(
        "EURUSDm", "H1", 1790208000, 1790300000
    )
    assert result["raw_record_count"] == 2
    assert result["spread_field_present"] is True
    assert result["spread_zero_count"] == 1
    assert result["spread_missing_or_negative_count"] == 0
    assert result["tick_volume_zero_count"] == 1
    assert result["read_only"] is True


def test_absent_spread_field_is_reported_as_missing_not_zero(monkeypatch):
    result = _manager(monkeypatch, _rates(include_spread=False)).get_historical_rates_diagnostics(
        "EURUSDm", "H1", 1790208000, 1790300000
    )
    assert result["spread_field_present"] is False
    assert result["spread_zero_count"] == 0
    assert result["spread_missing_or_negative_count"] == 2


def test_raw_diagnostics_fail_closed_without_existing_connection(monkeypatch):
    monkeypatch.setattr(connection_module, "MT5_AVAILABLE", True)
    manager = Mt5ConnectionManager()
    with pytest.raises(RuntimeError, match="not initialized"):
        manager.get_historical_rates_diagnostics("EURUSDm", "H1", 1790208000, 1790300000)


def test_raw_diagnostics_reject_invalid_or_oversized_windows(monkeypatch):
    manager = _manager(monkeypatch, _rates())
    with pytest.raises(ValueError):
        manager.get_historical_rates_diagnostics("EURUSDm", "H1", 1790300000, 1790208000)
    with pytest.raises(ValueError):
        manager.get_historical_rates_diagnostics("EURUSDm", "H1", 1790208000, 1790208000 + 367 * 86400)
