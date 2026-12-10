from __future__ import annotations

import json
from types import SimpleNamespace

import pytest

TOKEN = "s3cret-token-value"
H = {"X-LFT-Execution-Token": TOKEN}


def body(**kw):
    b = {"client_order_id": "abc-12345678", "symbol": "EURUSD", "side": "BUY", "volume": "0.10",
         "sl": "1.09500", "tp": "1.10800", "deviation_points": 10, "magic": 42, "expected_price": None}
    b.update(kw)
    return b


def no_trade_calls(fake):
    names = fake.names()
    return "order_send" not in names and "order_check" not in names


ENDPOINTS = ["/execution/orders", "/execution/order-check"]


@pytest.mark.parametrize("url", ENDPOINTS)
def test_disabled_by_default(client, fake, monkeypatch, url):
    monkeypatch.delenv("LFT_EXECUTION_ENABLED", raising=False)
    monkeypatch.setenv("LFT_EXECUTION_TOKEN", TOKEN)
    r = client.post(url, json=body(), headers=H)
    assert r.status_code == 403 and "disabled" in r.json()["detail"]["reasons"][0]
    assert no_trade_calls(fake)


@pytest.mark.parametrize("url", ENDPOINTS)
@pytest.mark.parametrize("headers", [{}, {"X-LFT-Execution-Token": "wrong"}])
def test_missing_or_wrong_token(client, fake, exec_env, url, headers):
    r = client.post(url, json=body(), headers=headers)
    assert r.status_code == 403 and "token" in r.json()["detail"]["reasons"][0]
    assert no_trade_calls(fake)


@pytest.mark.parametrize("url", ENDPOINTS)
def test_token_unset_always_rejected(client, fake, exec_env, monkeypatch, url):
    monkeypatch.delenv("LFT_EXECUTION_TOKEN")
    assert client.post(url, json=body(), headers=H).status_code == 403
    assert client.post(url, json=body(), headers={"X-LFT-Execution-Token": ""}).status_code == 403
    assert no_trade_calls(fake)


@pytest.mark.parametrize("url", ENDPOINTS)
def test_account_not_allow_listed(client, fake, exec_env, monkeypatch, url):
    monkeypatch.setenv("LFT_EXECUTION_ALLOWED_ACCOUNTS", "1@Other")
    r = client.post(url, json=body(), headers=H)
    assert r.status_code == 403 and "ALLOWED_ACCOUNTS" in r.json()["detail"]["reasons"][0]
    assert no_trade_calls(fake)


@pytest.mark.parametrize("url", ENDPOINTS)
@pytest.mark.parametrize("mode", [1, 2])
def test_non_demo_rejected(client, fake, exec_env, url, mode):
    fake.account.trade_mode = mode
    r = client.post(url, json=body(), headers=H)
    assert r.status_code == 403 and "DEMO" in r.json()["detail"]["reasons"][0]
    assert no_trade_calls(fake)


@pytest.mark.parametrize("url", ENDPOINTS)
@pytest.mark.parametrize(("field", "reason"), [
    ("trade_allowed", "trade_allowed"),
    ("trade_expert", "trade_expert"),
])
def test_account_trade_permissions_required(client, fake, exec_env, url, field, reason):
    setattr(fake.account, field, False)
    r = client.post(url, json=body(), headers=H)
    assert r.status_code == 403 and reason in r.json()["detail"]["reasons"][0]
    assert no_trade_calls(fake)


@pytest.mark.parametrize("url", ENDPOINTS)
def test_kill_file_blocks(client, fake, exec_env, url):
    (exec_env / "KILL").write_text("x")
    r = client.post(url, json=body(), headers=H)
    assert r.status_code == 403 and "kill" in r.json()["detail"]["reasons"][0]
    assert no_trade_calls(fake)


def test_guard_order_disabled_before_token(client, fake, monkeypatch):
    monkeypatch.setenv("LFT_EXECUTION_ENABLED", "false")
    r = client.post("/execution/orders", json=body())
    assert "disabled" in r.json()["detail"]["reasons"][0]


def test_mt5_unavailable_for_account_fails_closed(client, fake, exec_env):
    fake.account = None
    r = client.post("/execution/orders", json=body(), headers=H)
    assert r.status_code == 403 and no_trade_calls(fake)


def test_status_never_leaks_token(client, fake, exec_env):
    r = client.get("/execution/status")
    j = r.json()
    assert TOKEN not in r.text
    assert j["enabled"] is True and j["token_configured"] is True and j["allowed"] is True
    assert j["account_login"] == 116728040 and j["trade_mode"] == "DEMO" and j["kill_file_present"] is False
    assert j["allowed_accounts"] == ["116728040@MetaQuotes-Demo"]
    assert no_trade_calls(fake)


def test_status_default_disabled(client, fake, monkeypatch):
    for k in ("LFT_EXECUTION_ENABLED", "LFT_EXECUTION_TOKEN", "LFT_EXECUTION_ALLOWED_ACCOUNTS"):
        monkeypatch.delenv(k, raising=False)
    j = client.get("/execution/status").json()
    assert j["enabled"] is False and j["token_configured"] is False and j["allowed"] is False and j["reasons"]


@pytest.mark.parametrize(("field", "reason"), [
    ("trade_allowed", "trade_allowed"),
    ("trade_expert", "trade_expert"),
])
def test_status_reports_account_trade_permission_blocks(client, fake, exec_env, field, reason):
    setattr(fake.account, field, False)
    j = client.get("/execution/status").json()
    assert j["allowed"] is False and any(reason in item for item in j["reasons"])
    assert no_trade_calls(fake)


def test_status_reports_kill_file(client, fake, exec_env):
    (exec_env / "KILL").write_text("x")
    j = client.get("/execution/status").json()
    assert j["kill_file_present"] is True and j["allowed"] is False


def test_invalid_body_422(client, fake, exec_env):
    assert client.post("/execution/orders", json=body(client_order_id="short"), headers=H).status_code == 422
    assert client.post("/execution/orders", json=body(sl=None), headers=H).status_code == 422
    assert no_trade_calls(fake)


# ── order flow ────────────────────────────────────────────────────────────────

def position(sl=1.095, tp=1.108, comment="LFT abc-12345678", ticket=900, volume=0.1):
    return SimpleNamespace(ticket=ticket, symbol="EURUSD", sl=sl, tp=tp, comment=comment, volume=volume)


def with_fill(fake, sl=1.095, tp=1.108):
    fake.deals = [SimpleNamespace(ticket=777, position_id=900, comment="other", entry=0, volume=0.1)]

    def on_send(req):
        fake.positions.append(position(sl=sl, tp=tp))
    fake.on_send = on_send


def sends(fake):
    return [c for c in fake.calls if c[0] == "order_send"]


def test_filled_with_protection_verified(client, fake, exec_env):
    with_fill(fake)
    r = client.post("/execution/orders", json=body(), headers=H)
    assert r.status_code == 200
    j = r.json()
    assert j["status"] == "FILLED" and j["protection_verified"] is True
    assert j["position_ticket"] == 900 and j["volume_filled"] == "0.1" and j["price"] == "1.10012"
    assert j["sl_on_position"] == "1.09500" and j["tp_on_position"] == "1.10800"
    assert len(sends(fake)) == 1
    req = sends(fake)[0][1]
    assert req["action"] == 1 and req["type_filling"] == 0 and req["type_time"] == 0
    assert req["comment"] == "LFT abc-12345678" and req["sl"] == 1.095 and req["tp"] == 1.108 and req["magic"] == 42
    assert req["price"] == 1.10012 and req["volume"] == 0.1 and req["deviation"] == 10


def test_ioc_when_fok_not_allowed(client, fake, exec_env):
    fake.symbols["EURUSD"].filling_mode = 2
    with_fill(fake)
    client.post("/execution/orders", json=body(), headers=H)
    assert sends(fake)[0][1]["type_filling"] == 1


def test_protection_not_verified_when_sl_differs_or_missing(client, fake, exec_env):
    with_fill(fake, sl=0.0)
    j = client.post("/execution/orders", json=body(), headers=H).json()
    assert j["status"] == "FILLED" and j["protection_verified"] is False
    assert any("PROTECTION NOT VERIFIED" in d for d in j["details"])


def test_protection_half_point_tolerance(client, fake, exec_env):
    with_fill(fake, sl=1.09500 + 0.000004)  # < half point (0.000005)
    assert client.post("/execution/orders", json=body(), headers=H).json()["protection_verified"] is True


def test_partial(client, fake, exec_env):
    fake.send_result = SimpleNamespace(retcode=10009, order=555, deal=777, volume=0.04, price=1.10012, comment="")
    with_fill(fake)
    j = client.post("/execution/orders", json=body(), headers=H).json()
    assert j["status"] == "PARTIAL" and j["volume_filled"] == "0.04" and j["volume_requested"] == "0.10"


def test_partial_retcode(client, fake, exec_env):
    fake.send_result = SimpleNamespace(retcode=10010, order=555, deal=777, volume=0.1, price=1.1, comment="")
    with_fill(fake)
    assert client.post("/execution/orders", json=body(), headers=H).json()["status"] == "PARTIAL"


@pytest.mark.parametrize("code", [10006, 10013, 10016, 10018, 10019, 10004])
def test_definitive_reject(client, fake, exec_env, code):
    fake.send_result = SimpleNamespace(retcode=code, order=0, deal=0, volume=0.0, price=0.0, comment="no")
    j = client.post("/execution/orders", json=body(), headers=H).json()
    assert j["status"] == "REJECTED" and j["retcode"] == code and j["broker_comment"] == "no"
    assert len(sends(fake)) == 1  # never retried


def test_uncertain_exception(client, fake, exec_env):
    fake.send_exc = TimeoutError("boom")
    j = client.post("/execution/orders", json=body(), headers=H).json()
    assert j["status"] == "UNCERTAIN" and len(sends(fake)) == 1


def test_uncertain_none(client, fake, exec_env):
    fake.send_result = None
    j = client.post("/execution/orders", json=body(), headers=H).json()
    assert j["status"] == "UNCERTAIN" and len(sends(fake)) == 1


@pytest.mark.parametrize("code", [10012, 10031, 10008, 10011])
def test_uncertain_retcodes(client, fake, exec_env, code):
    fake.send_result = SimpleNamespace(retcode=code, order=5, deal=0, volume=0.0, price=0.0, comment="")
    j = client.post("/execution/orders", json=body(), headers=H).json()
    assert j["status"] == "UNCERTAIN" and len(sends(fake)) == 1


def test_order_check_failure_stops_before_send(client, fake, exec_env):
    fake.check_result = SimpleNamespace(retcode=10019, comment="No money", balance=0, equity=0, margin=0, margin_free=0)
    j = client.post("/execution/orders", json=body(), headers=H).json()
    assert j["status"] == "REJECTED" and j["retcode"] == 10019
    assert "order_check" in fake.names() and not sends(fake)


@pytest.mark.parametrize("mode", ["none", "exc"])
def test_order_check_unavailable_stops_before_send(client, fake, exec_env, mode):
    if mode == "none":
        fake.check_result = None
    else:
        fake.check_exc = RuntimeError("x")
    assert client.post("/execution/orders", json=body(), headers=H).json()["status"] == "REJECTED"
    assert not sends(fake)


@pytest.mark.parametrize("kw", [
    {"sl": "1.10050"},                      # BUY sl above bid
    {"tp": "1.09900"},                      # BUY tp below bid
    {"sl": "1.09995"},                      # inside stops_level (10 points = 0.00010)
    {"tp": "1.10005"},                      # inside stops_level
    {"volume": "0.005"}, {"volume": "0.015"}, {"volume": "1000"},
    {"sl": "1.095001"},                     # more decimals than digits
    {"expected_price": "1.10500"},
])
def test_buy_validation_rejects_without_trade_calls(client, fake, exec_env, kw):
    j = client.post("/execution/orders", json=body(**kw), headers=H).json()
    assert j["status"] == "REJECTED" and j["details"]
    assert no_trade_calls(fake)


@pytest.mark.parametrize("kw", [
    {"sl": "1.10050"},   # SELL sl must be above ask 1.10012 + stops -> below ask here
    {"tp": "1.10500"},   # SELL tp above ask
])
def test_sell_validation_rejects(client, fake, exec_env, kw):
    j = client.post("/execution/orders", json=body(side="SELL", **kw), headers=H).json()
    assert j["status"] == "REJECTED" and no_trade_calls(fake)


def test_sell_valid_uses_bid(client, fake, exec_env):
    fake.send_result = SimpleNamespace(retcode=10009, order=1, deal=777, volume=0.1, price=1.1, comment="")
    with_fill(fake, sl=1.105, tp=1.095)
    j = client.post("/execution/orders", json=body(side="SELL", sl="1.10500", tp="1.09500"), headers=H).json()
    assert j["status"] == "FILLED" and j["protection_verified"] is True
    r = sends(fake)[0][1]
    assert r["type"] == 1 and r["price"] == 1.1


def test_unknown_symbol_and_no_tick_rejected(client, fake, exec_env):
    assert client.post("/execution/orders", json=body(symbol="XXX"), headers=H).json()["status"] == "REJECTED"
    fake.ticks.clear()
    assert client.post("/execution/orders", json=body(), headers=H).json()["status"] == "REJECTED"
    assert no_trade_calls(fake)


def test_symbol_trade_mode_blocks_side(client, fake, exec_env):
    fake.symbols["EURUSD"].trade_mode = 2  # SHORTONLY
    assert client.post("/execution/orders", json=body(), headers=H).json()["status"] == "REJECTED"
    assert no_trade_calls(fake)


# ── duplicates / lookup ───────────────────────────────────────────────────────

def test_duplicate_open_position(client, fake, exec_env):
    fake.positions = [position()]
    j = client.post("/execution/orders", json=body(), headers=H).json()
    assert j["status"] == "DUPLICATE" and j["position_ticket"] == 900
    assert no_trade_calls(fake)


def test_duplicate_history_deal(client, fake, exec_env):
    fake.deals = [SimpleNamespace(ticket=5, order=4, position_id=3, comment="LFT abc-12345678", entry=0,
                                  volume=0.1, price=1.1, time=1_800_000_000)]
    j = client.post("/execution/orders", json=body(), headers=H).json()
    assert j["status"] == "DUPLICATE" and j["deal"] == 5 and j["position_ticket"] == 3
    assert no_trade_calls(fake)


def test_duplicate_active_order(client, fake, exec_env):
    fake.orders = [SimpleNamespace(ticket=8, comment="LFT abc-12345678")]
    assert client.post("/execution/orders", json=body(), headers=H).json()["status"] == "DUPLICATE"
    assert no_trade_calls(fake)


def test_duplicate_history_order_without_deal(client, fake, exec_env):
    fake.history_orders = [SimpleNamespace(ticket=8, comment="LFT abc-12345678", state=5, volume_initial=0.1)]
    assert client.post("/execution/orders", json=body(), headers=H).json()["status"] == "DUPLICATE"
    assert no_trade_calls(fake)


def test_duplicate_lookup_uses_integer_window(client, fake, exec_env):
    client.post("/execution/orders", json=body(), headers=H)
    c = [c for c in fake.calls if c[0] == "history_deals_get" and c[1]][0]
    lo, hi = c[1]
    assert type(lo) is int and type(hi) is int and 7 * 86400 <= hi - lo <= 10 * 86400


def test_lookup_not_found_and_never_sends(client, fake):
    r = client.get("/execution/orders/abc-12345678")
    assert r.status_code == 200 and r.json()["status"] == "NOT_FOUND"
    assert no_trade_calls(fake)


def test_lookup_found_filled(client, fake):
    fake.positions = [position()]
    fake.deals = [SimpleNamespace(ticket=5, order=4, position_id=900, comment="LFT abc-12345678", entry=0,
                                  volume=0.1, price=1.1, time=1_800_000_000)]
    j = client.get("/execution/orders/abc-12345678").json()
    assert j["status"] == "FILLED" and j["position_ticket"] == 900 and j["volume_filled"] == "0.1"
    assert no_trade_calls(fake)

@pytest.mark.parametrize(("position_sl", "position_tp", "expected"), [
    (1.095, 1.108, True),
    (1.094, 1.108, False),
    (1.095, 1.109, False),
    (0.0, 1.108, False),
])
def test_lookup_verifies_protection_against_historical_order(client, fake, position_sl, position_tp, expected):
    fake.positions = [position(sl=position_sl, tp=position_tp)]
    fake.deals = [SimpleNamespace(ticket=5, order=4, position_id=900, comment="LFT abc-12345678", entry=0,
                                  volume=0.1, price=1.1, time=1_800_000_000)]
    fake.history_orders = [SimpleNamespace(ticket=4, comment="LFT abc-12345678", volume_initial=0.1,
                                           sl=1.095, tp=1.108)]
    j = client.get("/execution/orders/abc-12345678").json()
    assert j["status"] == "FILLED"
    assert j["protection_verified"] is expected
    assert no_trade_calls(fake)


def test_lookup_cannot_verify_protection_without_historical_order(client, fake):
    fake.positions = [position()]
    fake.deals = [SimpleNamespace(ticket=5, order=4, position_id=900, comment="LFT abc-12345678", entry=0,
                                  volume=0.1, price=1.1, time=1_800_000_000)]
    j = client.get("/execution/orders/abc-12345678").json()
    assert j["status"] == "FILLED" and j["protection_verified"] is False
    assert any("PROTECTION NOT VERIFIED" in detail for detail in j["details"])
    assert no_trade_calls(fake)


def test_lookup_requires_no_guards_and_validates_id(client, fake):
    assert client.get("/execution/orders/x").status_code == 422


def test_lookup_active_order_is_uncertain(client, fake):
    fake.orders = [SimpleNamespace(ticket=8, comment="LFT abc-12345678")]
    assert client.get("/execution/orders/abc-12345678").json()["status"] == "UNCERTAIN"


# ── order-check endpoint ──────────────────────────────────────────────────────

def test_order_check_endpoint_ok_never_sends(client, fake, exec_env):
    j = client.post("/execution/order-check", json=body(), headers=H).json()
    assert j["ok"] is True and j["retcode"] == 0 and j["margin"] == "22.0"
    assert j["request"]["comment"] == "LFT abc-12345678"
    assert "order_check" in fake.names() and "order_send" not in fake.names()


def test_order_check_endpoint_invalid(client, fake, exec_env):
    j = client.post("/execution/order-check", json=body(sl="1.10050"), headers=H).json()
    assert j["ok"] is False and "order_check" not in fake.names()


def test_order_check_failure_reported(client, fake, exec_env):
    fake.check_result = SimpleNamespace(retcode=10019, comment="No money", balance=1, equity=1, margin=0, margin_free=0)
    j = client.post("/execution/order-check", json=body(), headers=H).json()
    assert j["ok"] is False and j["retcode_name"] == "NO_MONEY"


# ── journal ───────────────────────────────────────────────────────────────────

def test_journal_written_without_token(client, fake, exec_env):
    with_fill(fake)
    client.post("/execution/orders", json=body(), headers=H)
    path = exec_env / "sub" / "journal.jsonl"
    text = path.read_text(encoding="utf-8")
    assert TOKEN not in text
    events = [json.loads(line)["event"] for line in text.splitlines()]
    assert events == ["order_send_request", "order_send_response"]


def test_guard_block_is_journaled_without_token(client, fake, exec_env):
    client.post("/execution/orders", json=body(), headers={"X-LFT-Execution-Token": "wrong-token-xyz"})
    text = (exec_env / "sub" / "journal.jsonl").read_text(encoding="utf-8")
    assert "guard_blocked" in text and "wrong-token-xyz" not in text and TOKEN not in text


def test_journal_unavailable_refuses_to_send(client, fake, exec_env, monkeypatch):
    blocker = exec_env / "blocker"
    blocker.write_text("file")
    monkeypatch.setenv("LFT_EXECUTION_JOURNAL", str(blocker / "j.jsonl"))  # parent is a file
    j = client.post("/execution/orders", json=body(), headers=H).json()
    assert j["status"] == "REJECTED" and not sends(fake)
