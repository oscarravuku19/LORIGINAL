"""
MT5 broker server-time contract (S2). Verified against MetaTrader5 5.0.6231 on 2026-12-07.

MT5 bar/tick times are the broker server's WALL CLOCK, encoded as seconds since 1970 as if that
wall clock were UTC ("raw server time"). For MetaQuotes-Demo the wall clock is UTC+2 in winter
(verified live) and, by historical inference, UTC+3 in EU summer.

Verified MT5 Python API behaviour (Phase 0 + S2 probe):
  * copy_rates_* date arguments are compared with raw server time as plain epoch numbers:
      - int arguments are used as-is (preferred: no ambiguity);
      - timezone-aware datetimes are reduced to their epoch; the zone label has no other effect;
      - NAIVE datetimes are interpreted in the PC's local zone (live: shifted by -2 h on SAST).
  * copy_rates_range returns bars with  date_from <= open_time <= date_to  (both inclusive),
    ascending; [] when no bars (e.g. weekend); None when date_from > date_to.
  * copy_rates_from(date, n) returns the n bars ending AT OR BEFORE date (backwards).
  * The newest returned bar can be MT5's current (still forming) bar; no future bars are returned.
  * symbol_info_tick: time_msc has millisecond precision and time == time_msc // 1000.

This module performs NO timezone conversion. Converting raw server time to true UTC is the job of
the Java BrokerTimeConverter (stage S4). Python only preserves raw values and makes the domain explicit.
"""
from __future__ import annotations

import math
from datetime import datetime, timezone

#: Value of the `time_basis` field on every candle and tick returned by this service.
TIME_BASIS = "BROKER_SERVER_WALL_CLOCK"

#: Earliest plausible raw timestamp. Rejects MT5 "no data" epoch-0 values.
MIN_RAW = 946_684_800  # 2000-01-01

_FIXED = {"M1": 60, "M5": 300, "M15": 900, "M30": 1800, "H1": 3600, "H4": 14_400, "D1": 86_400}
#: Nominal lengths used only to size retrieval windows (never for bar boundaries).
NOMINAL_SECONDS = {**_FIXED, "W1": 604_800, "MN1": 2_678_400}


class AmbiguousDatetimeError(ValueError):
    """A datetime without an explicit UTC offset. MT5 would silently apply the PC's local zone."""


def epoch_seconds(dt: datetime) -> int:
    """
    Epoch seconds of a timezone-aware datetime, exactly as MT5 would use it (no added shift).
    Naive datetimes are rejected instead of guessed.
    """
    if dt.tzinfo is None or dt.utcoffset() is None:
        raise AmbiguousDatetimeError(
            f"Datetime {dt.isoformat()} has no UTC offset. Provide an explicit offset (e.g. 'Z'), "
            "or use server_from/server_to raw server-time seconds."
        )
    return math.floor(dt.timestamp())


def legacy_open_time(raw: int) -> datetime:
    """
    Legacy `open_time` encoding: the raw server wall clock rendered with a UTC offset.
    It is NOT true UTC. Kept unchanged for compatibility; new callers must use `server_time_raw`.
    """
    return datetime.fromtimestamp(raw, tz=timezone.utc)


def bar_open(raw: int, timeframe: str) -> int:
    """Open time (raw server time) of the bar containing `raw`, using MT5's bar boundaries."""
    tf = timeframe.upper()
    if tf in _FIXED:
        return raw // _FIXED[tf] * _FIXED[tf]
    day = raw // 86_400
    if tf == "W1":  # MT5 weeks open Sunday 00:00 server time (1970-01-01 was a Thursday)
        return (day - (day + 4) % 7) * 86_400
    if tf == "MN1":
        d = datetime.fromtimestamp(raw, tz=timezone.utc)
        return int(datetime(d.year, d.month, 1, tzinfo=timezone.utc).timestamp())
    raise ValueError(f"Unknown timeframe: {timeframe!r}")


def next_bar_open(open_raw: int, timeframe: str) -> int:
    """Open time of the bar following the bar that opens at `open_raw`."""
    tf = timeframe.upper()
    if tf in _FIXED:
        return open_raw + _FIXED[tf]
    if tf == "W1":
        return open_raw + 604_800
    if tf == "MN1":
        d = datetime.fromtimestamp(open_raw, tz=timezone.utc)
        y, m = (d.year + 1, 1) if d.month == 12 else (d.year, d.month + 1)
        return int(datetime(y, m, 1, tzinfo=timezone.utc).timestamp())
    raise ValueError(f"Unknown timeframe: {timeframe!r}")


def initial_window(timeframe: str, limit: int) -> int:
    """Window length (seconds) expected to contain about `limit` bars, allowing for weekends."""
    return NOMINAL_SECONDS[timeframe.upper()] * max(limit, 1) * 2 + 3 * 86_400


__all__ = [
    "TIME_BASIS", "MIN_RAW", "AmbiguousDatetimeError", "epoch_seconds", "legacy_open_time",
    "bar_open", "next_bar_open", "initial_window",
]
