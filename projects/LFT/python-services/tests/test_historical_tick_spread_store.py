"""Tick-derived per-bar spread aggregation and SQLite persistence tests."""
from datetime import datetime, timezone
import sqlite3
from types import SimpleNamespace

import numpy as np
import pytest

from app.mt5 import connection as connection_module
from app.mt5.connection import Mt5ConnectionManager
from app.services.historical_tick_spread_store import (
    HistoricalTickSpreadStore,
    aggregate_tick_spreads,
)


START = 1790208000


def test_aggregate_tick_spreads_keeps_opening_quote_and_distribution():
    ticks = [
        # Deliberately out of order: first/last must follow tick timestamps,
        # not the order supplied by the caller.
        {"time_msc": START * 1000 + 30, "spread_points": 40},
        {"time_msc": START * 1000 + 20, "spread_points": 8},
        {"time_msc": START * 1000 + 10, "spread_points": 8},
        {"time_msc": (START + 3600) * 1000 + 10, "spread_points": 12},
        {"time_msc": (START + 3600) * 1000 + 20, "spread_points": 20},
    ]
    rows = aggregate_tick_spreads(ticks, "EURUSDm", "H1", "0.00001", 5)

    assert len(rows) == 2
    assert rows[0]["bar_open_raw"] == START
    assert rows[0]["tick_count"] == 3
    assert rows[0]["first_tick_time_msc"] == START * 1000 + 10
    assert rows[0]["first_tick_spread_points"] == 8
    assert rows[0]["last_tick_spread_points"] == 40
    assert rows[0]["spread_min_points"] == 8
    assert rows[0]["spread_median_points"] == 8
    assert rows[0]["spread_average_points"] == pytest.approx(18.666667)
    assert rows[0]["spread_p95_points"] == 40
    assert rows[0]["spread_max_points"] == 40
    assert rows[1]["bar_open_raw"] == START + 3600


def test_aggregate_rejects_negative_tick_values_and_unknown_timeframe():
    with pytest.raises(ValueError, match="non-negative"):
        aggregate_tick_spreads(
            [{"time_msc": START * 1000, "spread_points": -1}],
            "EURUSDm", "H1", "0.00001", 5,
        )
    with pytest.raises(ValueError, match="Unsupported timeframe"):
        aggregate_tick_spreads(
            [{"time_msc": START * 1000, "spread_points": 8}],
            "EURUSDm", "H2", "0.00001", 5,
        )


def test_sqlite_store_upserts_and_reads_half_open_window(tmp_path):
    store = HistoricalTickSpreadStore(str(tmp_path / "spreads.sqlite3"))
    rows = aggregate_tick_spreads(
        [
            {"time_msc": START * 1000, "spread_points": 8},
            {"time_msc": (START + 3600) * 1000, "spread_points": 12},
        ],
        "EURUSDm", "H1", "0.00001", 5,
    )

    assert store.upsert_bars(rows) == 2
    assert store.upsert_bars([dict(rows[0], first_tick_spread_points=9)]) == 1
    loaded = store.get_bars("EURUSDm", "H1", START, START + 3600)

    assert len(loaded) == 1
    assert loaded[0]["first_tick_time_msc"] == START * 1000
    assert loaded[0]["first_tick_spread_points"] == 9
    assert loaded[0]["source"] == "MT5.copy_ticks_range"
    with pytest.raises(ValueError, match="greater"):
        store.get_bars("EURUSDm", "H1", START, START)



def test_store_migrates_legacy_database_with_nullable_first_tick_timestamp(tmp_path):
    database = tmp_path / "legacy-spreads.sqlite3"
    with sqlite3.connect(database) as db:
        db.execute("""
            CREATE TABLE historical_tick_spreads (
                symbol TEXT NOT NULL,
                timeframe TEXT NOT NULL,
                bar_open_raw INTEGER NOT NULL,
                point_size TEXT NOT NULL,
                digits INTEGER,
                tick_count INTEGER NOT NULL,
                first_tick_spread_points INTEGER NOT NULL,
                last_tick_spread_points INTEGER NOT NULL,
                spread_min_points INTEGER NOT NULL,
                spread_median_points REAL NOT NULL,
                spread_average_points REAL NOT NULL,
                spread_p95_points INTEGER NOT NULL,
                spread_max_points INTEGER NOT NULL,
                zero_spread_count INTEGER NOT NULL,
                source TEXT NOT NULL,
                imported_at_utc TEXT NOT NULL,
                PRIMARY KEY (symbol, timeframe, bar_open_raw)
            )
        """)

    store = HistoricalTickSpreadStore(str(database))
    with sqlite3.connect(database) as db:
        columns = {row[1] for row in db.execute(
            "PRAGMA table_info(historical_tick_spreads)"
        ).fetchall()}

    assert "first_tick_time_msc" in columns
    assert store.get_bars("EURUSDm", "H1", START, START + 3600) == []


def test_mt5_tick_import_normalizes_quotes_without_reinitializing(monkeypatch):
    ticks = np.array([
        (START, START * 1000, 1.10000, 1.10008),
        (START + 1, (START + 1) * 1000, 1.10000, 1.10040),
        (START + 3600, (START + 3600) * 1000, 1.10000, 1.10010),
    ], dtype=[
        ("time", "i8"), ("time_msc", "i8"),
        ("bid", "f8"), ("ask", "f8"),
    ])
    calls = {}
    fake_mt5 = SimpleNamespace(
        COPY_TICKS_ALL=0,
        symbol_select=lambda symbol, selected: True,
        symbol_info=lambda symbol: SimpleNamespace(point=0.00001, digits=5),
        copy_ticks_range=lambda symbol, start, end, flags: (
            calls.update(symbol=symbol, start=start, end=end, flags=flags) or ticks
        ),
        last_error=lambda: (1, "no error"),
        initialize=lambda **kwargs: pytest.fail("tick import must not initialize MT5"),
    )
    monkeypatch.setattr(connection_module, "mt5", fake_mt5)
    monkeypatch.setattr(connection_module, "MT5_AVAILABLE", True)
    manager = Mt5ConnectionManager()
    manager._initialized = True

    result = manager.get_historical_ticks_for_spread_import(
        "EURUSDm", START, START + 7200,
    )

    assert result["valid_quote_count"] == 3
    assert [x[1] for x in result["ticks"]] == [8, 40, 10]
    assert calls["start"] == datetime.fromtimestamp(START, tz=timezone.utc)
    assert calls["end"] == datetime.fromtimestamp(START + 7200, tz=timezone.utc)
    assert calls["flags"] == 0


def test_mt5_tick_import_requires_existing_connection(monkeypatch):
    monkeypatch.setattr(connection_module, "MT5_AVAILABLE", True)
    manager = Mt5ConnectionManager()
    with pytest.raises(RuntimeError, match="not initialized"):
        manager.get_historical_ticks_for_spread_import("EURUSDm", START, START + 60)
