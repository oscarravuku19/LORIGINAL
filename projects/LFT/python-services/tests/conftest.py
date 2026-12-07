"""Shared fixtures: a fully fake MetaTrader5 module. No MT5 terminal is ever contacted."""
from __future__ import annotations

from types import SimpleNamespace

import pytest
from fastapi.testclient import TestClient

from app.api.routes import account as account_routes
from app.api.routes import execution as execution_routes
from app.main import app
from app.services import account_service, execution_service


class FakeConn:
    def ensure_connected(self) -> bool:
        return True


class FakeMt5:
    ORDER_FILLING_FOK = 0
    ORDER_FILLING_IOC = 1
    ORDER_FILLING_RETURN = 2
    TRADE_ACTION_DEAL = 1
    ORDER_TYPE_BUY = 0
    ORDER_TYPE_SELL = 1
    ORDER_TIME_GTC = 0

    def __init__(self) -> None:
        self.calls: list[tuple] = []
        self.account = SimpleNamespace(
            login=116728040, server="MetaQuotes-Demo", company="MetaQuotes", currency="USD",
            balance=10000.0, equity=10001.5, margin=0.0, margin_free=10001.5, margin_level=0.0,
            leverage=100, trade_mode=0, trade_allowed=True, trade_expert=True,
        )
        self.symbols = {"EURUSD": SimpleNamespace(
            digits=5, point=0.00001, trade_tick_size=0.00001, trade_tick_value=1.0,
            trade_tick_value_profit=1.0, trade_tick_value_loss=1.0, trade_contract_size=100000.0,
            volume_min=0.01, volume_max=100.0, volume_step=0.01, currency_base="EUR",
            currency_profit="USD", currency_margin="EUR", trade_stops_level=10, trade_freeze_level=0,
            spread=12, trade_mode=4, filling_mode=1,
        )}
        self.ticks = {"EURUSD": SimpleNamespace(bid=1.10000, ask=1.10012, time=1_800_000_000,
                                                time_msc=1_800_000_000_123)}
        self.positions: list = []
        self.orders: list = []
        self.deals: list | None = []
        self.history_orders: list = []
        self.check_result = SimpleNamespace(retcode=0, balance=10000.0, equity=10000.0, margin=22.0,
                                            margin_free=9978.0, comment="Done")
        self.check_exc: Exception | None = None
        self.send_result = SimpleNamespace(retcode=10009, order=555, deal=777, volume=0.10, price=1.10012,
                                           comment="Request executed")
        self.send_exc: Exception | None = None
        self.on_send = None  # callable(request) to simulate resulting position

    # --- trade calls (must never run unless every guard passes) ---
    def order_check(self, request):
        self.calls.append(("order_check", request))
        if self.check_exc:
            raise self.check_exc
        return self.check_result

    def order_send(self, request):
        self.calls.append(("order_send", request))
        if self.send_exc:
            raise self.send_exc
        if self.on_send:
            self.on_send(request)
        return self.send_result

    # --- read calls ---
    def last_error(self):
        return (1, "Success")

    def account_info(self):
        self.calls.append(("account_info",))
        return self.account

    def symbol_info(self, symbol):
        return self.symbols.get(symbol)

    def symbol_select(self, symbol, flag):
        return symbol in self.symbols

    def symbol_info_tick(self, symbol):
        return self.ticks.get(symbol)

    def positions_get(self, ticket=None, symbol=None):
        self.calls.append(("positions_get", ticket, symbol))
        out = list(self.positions)
        if ticket is not None:
            out = [p for p in out if p.ticket == ticket]
        if symbol is not None:
            out = [p for p in out if p.symbol == symbol]
        return out or None

    def orders_get(self, **kw):
        return list(self.orders) or None

    def history_deals_get(self, *args, ticket=None):
        self.calls.append(("history_deals_get", args, ticket))
        if self.deals is None:
            return None
        if ticket is not None:
            return [d for d in self.deals if d.ticket == ticket] or None
        return list(self.deals) or None

    def history_orders_get(self, *args, **kw):
        return list(self.history_orders) or None

    def names(self) -> list[str]:
        return [c[0] for c in self.calls]


@pytest.fixture
def fake(monkeypatch) -> FakeMt5:
    f = FakeMt5()
    monkeypatch.setattr(account_service, "mt5", f)
    monkeypatch.setattr(execution_service, "mt5", f)
    return f


@pytest.fixture
def client(fake):
    acct = account_service.AccountService(FakeConn())
    app.dependency_overrides[account_routes.get_account_service] = lambda: acct
    app.dependency_overrides[execution_routes.get_execution_service] = lambda: execution_service.ExecutionService(
        FakeConn(), acct)
    yield TestClient(app)
    app.dependency_overrides.clear()


@pytest.fixture
def exec_env(monkeypatch, tmp_path):
    """Execution fully enabled for the fake demo account; kill file absent."""
    monkeypatch.setenv("LFT_EXECUTION_ENABLED", "true")
    monkeypatch.setenv("LFT_EXECUTION_TOKEN", "s3cret-token-value")
    monkeypatch.setenv("LFT_EXECUTION_ALLOWED_ACCOUNTS", "116728040@MetaQuotes-Demo")
    monkeypatch.setenv("LFT_EXECUTION_KILL_FILE", str(tmp_path / "KILL"))
    monkeypatch.setenv("LFT_EXECUTION_JOURNAL", str(tmp_path / "sub" / "journal.jsonl"))
    return tmp_path
