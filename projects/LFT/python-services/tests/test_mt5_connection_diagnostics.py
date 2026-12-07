"""Read-only MT5 diagnostics must use the existing connection only."""
from types import SimpleNamespace

import pytest

from app.mt5 import connection as connection_module
from app.mt5.connection import Mt5ConnectionManager


def test_diagnostics_reads_raw_trade_mode_without_reconnecting(monkeypatch):
    fake_mt5 = SimpleNamespace(
        account_info=lambda: SimpleNamespace(
            trade_mode=2,
            server="Exness-MT5Trial5",
            company="MetaQuotes Ltd.",
            trade_allowed=False,
            trade_expert=True,
        ),
        terminal_info=lambda: SimpleNamespace(
            connected=True,
            name="MetaTrader 5",
            company="MetaQuotes Ltd.",
            tradeapi_disabled=False,
        ),
        initialize=lambda **kwargs: pytest.fail("diagnostics must not initialize MT5"),
    )
    monkeypatch.setattr(connection_module, "mt5", fake_mt5)
    monkeypatch.setattr(connection_module, "MT5_AVAILABLE", True)

    manager = Mt5ConnectionManager()
    manager._initialized = True

    result = manager.get_diagnostics()

    assert result["connected"] is True
    assert result["server"] == "Exness-MT5Trial5"
    assert result["trade_mode_raw"] == 2
    assert result["trade_mode_label"] == "REAL"
    assert result["terminal_tradeapi_disabled"] is False
    assert result["terminal_trade_allowed"] is False


def test_diagnostics_fails_closed_when_existing_connection_is_not_initialized(monkeypatch):
    fake_mt5 = SimpleNamespace(
        account_info=lambda: pytest.fail("must not query account when disconnected"),
        terminal_info=lambda: pytest.fail("must not query terminal when disconnected"),
        initialize=lambda **kwargs: pytest.fail("must not initialize MT5"),
    )
    monkeypatch.setattr(connection_module, "mt5", fake_mt5)
    monkeypatch.setattr(connection_module, "MT5_AVAILABLE", True)

    manager = Mt5ConnectionManager()

    with pytest.raises(RuntimeError, match="not initialized"):
        manager.get_diagnostics()
