from __future__ import annotations

from types import SimpleNamespace

from app.services import account_service


def test_account_mapping(client, fake):
    r = client.get("/account")
    assert r.status_code == 200
    j = r.json()
    assert j["login"] == 116728040 and j["server"] == "MetaQuotes-Demo"
    assert j["trade_mode"] == "DEMO" and j["balance"] == "10000.0" and j["leverage"] == 100
    assert j["trade_allowed"] is True


def test_account_trade_modes(client, fake):
    for code, name in ((1, "CONTEST"), (2, "REAL")):
        fake.account.trade_mode = code
        assert client.get("/account").json()["trade_mode"] == name


def test_account_nulls_and_503(client, fake):
    fake.account.company = None
    assert client.get("/account").json()["company"] is None
    fake.account = None
    assert client.get("/account").status_code == 503


def test_spec_mapping(client, fake):
    r = client.get("/symbols/EURUSD/spec")
    assert r.status_code == 200
    j = r.json()
    assert j["digits"] == 5 and j["point"] == "1e-05" or j["point"] == "0.00001"
    assert j["bid"] == "1.10000" and j["ask"] == "1.10012"
    assert j["trade_mode"] == "FULL" and j["filling_mode"] == "FOK"
    assert j["filling_mode_flags"] == 1
    assert j["stops_level"] == 10 and j["spread_points"] == 12 and j["tick_time_msc"] == 1_800_000_000_123
    assert j["volume_step"] == "0.01"


def test_spec_unknown_404_and_null_tick(client, fake):
    assert client.get("/symbols/NOPE/spec").status_code == 404
    fake.ticks.clear()
    j = client.get("/symbols/EURUSD/spec").json()
    assert j["bid"] is None and j["ask"] is None and j["tick_time_msc"] is None


def test_spec_missing_attributes_are_null(client, fake):
    fake.symbols["EURUSD"] = SimpleNamespace(digits=5, point=0.00001)
    j = client.get("/symbols/EURUSD/spec").json()
    assert j["volume_min"] is None and j["trade_mode"] is None and j["filling_mode"] is None
    assert j["filling_mode_flags"] is None


def test_positions_mapping(client, fake):
    fake.positions = [
        SimpleNamespace(ticket=1, identifier=1, symbol="EURUSD", type=1, volume=0.1, price_open=1.1,
                        sl=1.101, tp=0.0, price_current=1.0999, profit=2.5, swap=0.0, time=1_800_000_000,
                        time_msc=1_800_000_000_500, magic=42, comment="LFT abc"),
    ]
    j = client.get("/positions").json()
    assert j[0]["type"] == "SELL" and j[0]["price_open"] == "1.10000" and j[0]["sl"] == "1.10100"
    assert j[0]["tp"] is None and j[0]["time_raw"] == 1_800_000_000 and j[0]["comment"] == "LFT abc"


def test_positions_empty(client, fake):
    assert client.get("/positions").json() == []


def test_deals_integer_bounds_and_mapping(client, fake):
    fake.deals = [
        SimpleNamespace(ticket=9, order=5, position_id=1, symbol="EURUSD", type=0, entry=0, volume=0.1,
                        price=1.1, profit=0.0, commission=-0.7, swap=0.0, fee=0.0, time=1_800_000_100,
                        time_msc=1_800_000_100_000, magic=42, comment="LFT abc"),
        SimpleNamespace(ticket=10, order=0, position_id=0, symbol="", type=2, entry=0, volume=0.0,
                        price=0.0, profit=100.0, commission=0.0, swap=0.0, fee=0.0, time=1_800_000_200,
                        time_msc=1_800_000_200_000, magic=0, comment="deposit"),
    ]
    r = client.get("/history/deals", params={"server_from": 1_800_000_000, "server_to": 1_800_000_200})
    assert r.status_code == 200
    call = [c for c in fake.calls if c[0] == "history_deals_get"][0]
    assert call[1] == (1_800_000_000, 1_800_000_199) and all(type(a) is int for a in call[1])
    j = r.json()
    assert [d["ticket"] for d in j] == [9]  # half-open: raw 1_800_000_200 excluded
    assert j[0]["type"] == "BUY" and j[0]["entry"] == "IN" and j[0]["commission"] == "-0.7"


def test_deals_balance_deal_has_null_symbol(client, fake):
    fake.deals = [SimpleNamespace(ticket=10, order=0, position_id=0, symbol="", type=2, entry=0, volume=0.0,
                                  price=0.0, profit=100.0, commission=0.0, swap=0.0, fee=0.0,
                                  time=1_800_000_050, time_msc=1_800_000_050_000, magic=0, comment="")]
    j = client.get("/history/deals", params={"server_from": 1_800_000_000, "server_to": 1_800_000_100}).json()
    assert j[0]["symbol"] is None and j[0]["type"] == "BALANCE"


def test_deals_validation(client, fake):
    assert client.get("/history/deals", params={"server_from": 5, "server_to": 10}).status_code == 400
    assert client.get("/history/deals", params={"server_from": 1_800_000_100, "server_to": 1_800_000_100}).status_code == 400
    assert client.get("/history/deals").status_code == 422
    assert client.get("/history/deals", params={"server_from": "2025-01-01", "server_to": "2025-01-02"}).status_code == 422


def test_deals_none_with_ok_error_is_empty_and_error_is_503(client, fake, monkeypatch):
    fake.deals = None
    p = {"server_from": 1_800_000_000, "server_to": 1_800_000_100}
    assert client.get("/history/deals", params=p).json() == []
    monkeypatch.setattr(fake, "last_error", lambda: (-1, "Terminal: Call failed"))
    assert client.get("/history/deals", params=p).status_code == 503


def test_no_trade_calls_on_read_endpoints(client, fake):
    client.get("/account"); client.get("/positions"); client.get("/symbols/EURUSD/spec")
    assert "order_send" not in fake.names() and "order_check" not in fake.names()
    assert account_service.mt5 is fake
