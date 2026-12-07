"""S2 raw-timestamp contract tests. Deterministic: a fake MT5 module reproduces the API semantics
verified live on 2026-12-07 (MetaTrader5 5.0.6231). No live MT5, no database."""
from __future__ import annotations

from datetime import datetime, timedelta, timezone
from types import SimpleNamespace

import numpy as np
import pytest
from fastapi import HTTPException

from app.api.routes import candles as candles_route
from app.mt5 import server_time as st
from app.services import candle_service as cs
from app.services.candle_service import CandleService

UTC = timezone.utc
DTYPE = [("time", "<i8"), ("open", "<f8"), ("high", "<f8"), ("low", "<f8"), ("close", "<f8"),
         ("tick_volume", "<u8"), ("spread", "<i4"), ("real_volume", "<u8")]


def W(iso: str) -> int:
    """Raw server-wall seconds for a wall-clock reading (no zone semantics)."""
    return int(datetime.fromisoformat(iso).replace(tzinfo=UTC).timestamp())


def h1_week(start_iso: str, hours: int) -> list[tuple]:
    """Synthetic H1 bars Mon-Fri only (server time), like MT5 sessions. SIMULATED test data."""
    out, t = [], W(start_iso)
    for i in range(hours):
        d = datetime.fromtimestamp(t, UTC)
        if d.weekday() < 5:
            p = 1.08 + i * 1e-5
            out.append((t, p, p + 2e-4, p - 2e-4, p + 1e-5, 100 + i, 2, 0))
        t += 3600
    return out


class FakeMt5:
    """Read-only stand-in honouring the verified semantics (no trade functions exist here)."""

    def __init__(self, bars, digits=5, tick=None):
        self.bars = sorted(bars, key=lambda b: b[0])
        self.calls: list[tuple] = []
        self.digits = digits
        self.tick = tick

    def _arr(self, rows):
        return np.array(rows, dtype=DTYPE)

    @staticmethod
    def _arg(x):
        if isinstance(x, datetime):
            if x.tzinfo is None:  # MT5 applies the PC zone to naive datetimes (live: SAST, +2 h)
                return int((x - timedelta(hours=2)).replace(tzinfo=UTC).timestamp())
            return int(x.timestamp())
        return int(x)

    def copy_rates_range(self, symbol, tf, a, b):
        self.calls.append(("range", a, b))
        a, b = self._arg(a), self._arg(b)
        if a > b:
            return None
        return self._arr([r for r in self.bars if a <= r[0] <= b])

    def copy_rates_from(self, symbol, tf, a, n):  # verified: backwards, ending at or before a
        self.calls.append(("from", a, n))
        a = self._arg(a)
        return self._arr([r for r in self.bars if r[0] <= a][-n:])

    def copy_rates_from_pos(self, symbol, tf, pos, n):
        self.calls.append(("from_pos", pos, n))
        return self._arr(self.bars[max(0, len(self.bars) - pos - n):len(self.bars) - pos])

    def symbol_select(self, *_):
        return True

    def symbol_info(self, _):
        return SimpleNamespace(digits=self.digits)

    def symbol_info_tick(self, _):
        return self.tick

    def last_error(self):
        return (1, "Success")


class Conn:
    def ensure_connected(self):
        return True


@pytest.fixture
def fake(monkeypatch):
    def install(bars, **kw):
        f = FakeMt5(bars, **kw)
        monkeypatch.setattr(cs, "mt5", f)
        monkeypatch.setattr(cs, "MT5_AVAILABLE", True)
        return f
    return install


def raws(candles):
    return [c.server_time_raw for c in candles]


# ── raw timestamp preservation ───────────────────────────────────────────────

def test_raw_timestamp_preserved_and_legacy_encoding_unchanged(fake):
    fake([(1796425200, 1.08293, 1.08305, 1.0826, 1.08271, 13830, 2, 0)])
    c = CandleService(Conn()).get_candles("EURUSD", "H1", limit=1)[0]
    body = c.model_dump(mode="json")
    assert body["server_time_raw"] == 1796425200
    assert body["open_time"] == "2026-12-04T23:00:00Z"  # legacy: same wall clock, "Z" encoding (not true UTC)
    assert body["time_basis"] == "BROKER_SERVER_WALL_CLOCK"
    assert body["is_current_bar"] is True
    assert body["close"] == "1.08271"


def test_tick_preserves_milliseconds(fake):
    # Values from the live Test A first tick (2026-12-07).
    fake([], tick=SimpleNamespace(time=1796634225, time_msc=1796634225499, bid=1.0830899999999999, ask=1.08312, last=0.0))
    t = CandleService(Conn()).get_latest_tick("EURUSD").model_dump(mode="json")
    assert t["time_msc"] == 1796634225499
    assert t["server_time_raw"] == 1796634225
    assert t["time"] == "2026-12-07T09:03:45Z"  # legacy field unchanged: whole seconds
    assert t["time_basis"] == "BROKER_SERVER_WALL_CLOCK"


def test_tick_inconsistent_msc_is_not_reported(fake):
    fake([], tick=SimpleNamespace(time=1796634225, time_msc=1796634999000, bid=1.1, ask=1.2, last=0.0))
    assert CandleService(Conn()).get_latest_tick("EURUSD").time_msc is None


# ── explicit time zones / conversions ────────────────────────────────────────

def test_aware_datetimes_map_to_their_epoch_without_shift():
    utc = datetime(2026, 12, 4, 21, tzinfo=UTC)
    plus2 = datetime(2026, 12, 4, 23, tzinfo=timezone(timedelta(hours=2)))
    assert st.epoch_seconds(utc) == st.epoch_seconds(plus2) == W("2026-12-04T21:00")


def test_naive_datetimes_are_rejected():
    with pytest.raises(st.AmbiguousDatetimeError):
        st.epoch_seconds(datetime(2026, 12, 4, 21))


def test_service_passes_integer_bounds_to_mt5(fake):
    f = fake(h1_week("2026-11-30T00:00", 24 * 7))
    CandleService(Conn()).get_candles("EURUSD", "H1", datetime(2026, 12, 4, 21, tzinfo=UTC), datetime(2026, 12, 4, 23, tzinfo=UTC))
    rng = [c for c in f.calls if c[0] == "range"]
    assert rng == [("range", W("2026-12-04T21:00"), W("2026-12-04T23:00"))]
    assert all(isinstance(x, int) for x in rng[0][1:])


def test_route_rejects_naive_datetimes_with_400(fake):
    fake(h1_week("2026-11-30T00:00", 48))
    with pytest.raises(HTTPException) as e:
        candles_route.get_candles("EURUSD", "H1", from_dt=datetime(2026, 12, 4, 21), to_dt=None, server_from=None, server_to=None,
                                  limit=10, service=CandleService(Conn()))
    assert e.value.status_code == 400 and "offset" in e.value.detail


@pytest.mark.parametrize("kwargs", [
    {"server_to": W("2026-12-04T23:00")},
    {"server_from": W("2026-12-04T23:00"), "server_to": W("2026-12-04T22:00")},
    {"server_from": 0},
    {"server_from": W("2026-12-04T21:00"), "from_dt": datetime(2026, 12, 4, tzinfo=UTC)},
])
def test_invalid_window_arguments_rejected(fake, kwargs):
    fake([])
    with pytest.raises(ValueError):
        CandleService(Conn()).get_candles("EURUSD", "H1", **kwargs)


# ── forward chronological retrieval and boundaries ───────────────────────────

def test_from_only_is_forward_not_backward(fake):
    """D12/D13: legacy `from` returns bars at/after `from`, ascending (MT5 copy_rates_from goes backwards)."""
    fake(h1_week("2026-11-30T00:00", 24 * 7))
    out = CandleService(Conn()).get_candles("EURUSD", "H1", datetime(2026, 12, 2, 10, tzinfo=UTC), limit=3)
    assert raws(out) == [W("2026-12-02T10:00"), W("2026-12-02T11:00"), W("2026-12-02T12:00")]


def test_server_window_is_half_open_and_pages_without_duplicates_or_gaps(fake):
    fake(h1_week("2026-11-30T00:00", 24 * 7))
    svc = CandleService(Conn())
    a, b, c = W("2026-12-04T20:00"), W("2026-12-04T22:00"), W("2026-12-05T00:00")
    first = raws(svc.get_candles("EURUSD", "H1", server_from=a, server_to=b))
    second = raws(svc.get_candles("EURUSD", "H1", server_from=b, server_to=c))
    assert first == [W("2026-12-04T20:00"), W("2026-12-04T21:00")]
    assert second == [W("2026-12-04T22:00"), W("2026-12-04T23:00")]
    assert not set(first) & set(second)


def test_unaligned_bounds_include_only_bars_opening_inside(fake):
    fake(h1_week("2026-11-30T00:00", 24 * 7))
    out = CandleService(Conn()).get_candles("EURUSD", "H1", server_from=W("2026-12-04T21:30"), server_to=W("2026-12-04T23:00"))
    assert raws(out) == [W("2026-12-04T22:00")]


def test_legacy_range_stays_inclusive(fake):
    fake(h1_week("2026-11-30T00:00", 24 * 7))
    out = CandleService(Conn()).get_candles("EURUSD", "H1", datetime(2026, 12, 4, 21, tzinfo=UTC), datetime(2026, 12, 4, 23, tzinfo=UTC))
    assert raws(out) == [W("2026-12-04T21:00"), W("2026-12-04T22:00"), W("2026-12-04T23:00")]


def test_limit_takes_the_first_bars_of_the_window(fake):
    fake(h1_week("2026-11-30T00:00", 24 * 7))
    out = CandleService(Conn()).get_candles("EURUSD", "H1", server_from=W("2026-12-01T00:00"), limit=5)
    assert raws(out) == [W(f"2026-12-01T0{h}:00") for h in range(5)]


def test_weekend_window_is_empty_and_spanning_window_skips_weekend(fake):
    fake(h1_week("2026-11-30T00:00", 24 * 9))
    svc = CandleService(Conn())
    assert svc.get_candles("EURUSD", "H1", server_from=W("2026-12-05T06:00"), server_to=W("2026-12-05T18:00")) == []
    out = raws(svc.get_candles("EURUSD", "H1", server_from=W("2026-12-04T22:00"), server_to=W("2026-12-07T02:00")))
    assert out == [W("2026-12-04T22:00"), W("2026-12-04T23:00"), W("2026-12-07T00:00"), W("2026-12-07T01:00")]


def test_start_after_current_bar_returns_empty_without_future_bars(fake):
    f = fake(h1_week("2026-11-30T00:00", 24 * 5))
    out = CandleService(Conn()).get_candles("EURUSD", "H1", server_from=W("2026-12-10T00:00"))
    assert out == []
    assert not [c for c in f.calls if c[0] == "range"]  # no MT5 range call beyond the current bar


def test_current_bar_flag_only_on_mt5_current_bar(fake):
    fake(h1_week("2026-11-30T00:00", 24 * 5))
    out = CandleService(Conn()).get_candles("EURUSD", "H1", server_from=W("2026-12-04T21:00"))
    assert [c.is_current_bar for c in out] == [False, False, True]


def test_empty_mt5_result(fake):
    fake([])
    assert CandleService(Conn()).get_candles("EURUSD", "H1", server_from=W("2026-12-01T00:00")) == []
    assert CandleService(Conn()).get_candles("EURUSD", "H1") == []


# ── duplicates ───────────────────────────────────────────────────────────────

def test_identical_duplicate_rows_are_collapsed(fake):
    bars = h1_week("2026-12-01T00:00", 3)
    fake(bars + [bars[1]])
    out = CandleService(Conn()).get_candles("EURUSD", "H1", limit=10)
    assert raws(out) == [b[0] for b in bars]


def test_conflicting_duplicate_rows_are_dropped_not_guessed(fake):
    bars = h1_week("2026-12-01T00:00", 3)
    t, *_ = bars[1]
    fake(bars + [(t, 9.0, 9.1, 8.9, 9.0, 1, 2, 0)])
    out = CandleService(Conn()).get_candles("EURUSD", "H1", limit=10)
    assert t not in raws(out)
    assert raws(out) == [bars[0][0], bars[2][0]]


# ── DST transitions (raw server-time domain) ─────────────────────────────────

@pytest.mark.parametrize("friday, monday", [("2026-10-23", "2026-10-26"), ("2026-03-27", "2026-03-30")])
def test_window_across_eu_dst_weekend_is_chronological(fake, friday, monday):
    fake(h1_week(f"{friday}T00:00", 24 * 4))
    out = raws(CandleService(Conn()).get_candles("EURUSD", "H1", server_from=W(f"{friday}T20:00"), server_to=W(f"{monday}T03:00")))
    assert out == sorted(set(out))
    assert out[:4] == [W(f"{friday}T{h}:00") for h in (20, 21, 22, 23)]
    assert out[4:] == [W(f"{monday}T0{h}:00") for h in (0, 1, 2)]


@pytest.mark.parametrize("raw_iso, tf, expected_iso", [
    ("2026-10-25T03:30", "H1", "2026-10-25T03:00"),   # EU autumn overlap hour (wall clock): plain arithmetic
    ("2026-03-29T03:30", "H4", "2026-03-29T00:00"),   # EU spring gap hour
    ("2026-12-04T23:59", "W1", "2026-11-29T00:00"),   # MT5 week opens Sunday
    ("2026-12-04T23:59", "MN1", "2026-12-01T00:00"),
])
def test_bar_boundaries_are_wall_clock_arithmetic(raw_iso, tf, expected_iso):
    assert st.bar_open(W(raw_iso), tf) == W(expected_iso)


def test_next_bar_open_calendar_timeframes():
    assert st.next_bar_open(W("2026-12-01T00:00"), "MN1") == W("2027-01-01T00:00")
    assert st.next_bar_open(W("2026-11-29T00:00"), "W1") == W("2026-12-06T00:00")


# ── compatibility ─────────────────────────────────────────────────────────────

def test_legacy_response_fields_still_present(fake):
    fake(h1_week("2026-12-01T00:00", 2))
    body = CandleService(Conn()).get_candles("EURUSD", "H1", limit=2)[0].model_dump(mode="json")
    for k in ("open_time", "open", "high", "low", "close", "tick_volume", "real_volume", "spread"):
        assert k in body
