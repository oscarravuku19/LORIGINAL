"""
Persistent, read-only historical tick spread aggregation.

Raw ticks are processed in memory and are not retained. Only per-bar spread
statistics are stored in SQLite. The first tick spread is kept separately so
a bar's later ticks are never mistaken for an opening quote.
"""
from __future__ import annotations

import math
import os
import sqlite3
import threading
from collections import defaultdict
from datetime import datetime, timedelta, timezone
from pathlib import Path
from statistics import median
from typing import Any

_TIMEFRAME_SECONDS = {
    "M1": 60, "M5": 300, "M15": 900, "M30": 1800,
    "H1": 3600, "H4": 14400, "D1": 86400,
}


def _bar_open(timestamp_ms: int, timeframe: str) -> int:
    """Map a raw epoch timestamp to its UTC-aligned MT5 timeframe bucket."""
    seconds = timestamp_ms // 1000
    tf = timeframe.upper()
    if tf in _TIMEFRAME_SECONDS:
        width = _TIMEFRAME_SECONDS[tf]
        return (seconds // width) * width
    dt = datetime.fromtimestamp(seconds, tz=timezone.utc)
    if tf == "W1":
        midnight = dt.replace(hour=0, minute=0, second=0, microsecond=0)
        return int((midnight - timedelta(days=midnight.weekday())).timestamp())
    if tf == "MN1":
        return int(dt.replace(day=1, hour=0, minute=0, second=0, microsecond=0).timestamp())
    raise ValueError(f"Unsupported timeframe for tick spread aggregation: {timeframe}")


def aggregate_tick_spreads(
    ticks: list[Any], symbol: str, timeframe: str, point_size: str, digits: int | None,
) -> list[dict[str, Any]]:
    """Aggregate valid chronological ticks into one spread-statistics row per bar."""
    grouped: dict[int, list[tuple[int, int]]] = defaultdict(list)
    for tick in ticks:
        if isinstance(tick, dict):
            timestamp = int(tick["time_msc"])
            spread = int(tick["spread_points"])
        else:
            timestamp, spread = int(tick[0]), int(tick[1])
        if timestamp < 0 or spread < 0:
            raise ValueError("Tick timestamps and spread points must be non-negative.")
        grouped[_bar_open(timestamp, timeframe)].append((timestamp, spread))

    rows: list[dict[str, Any]] = []
    for bar_open in sorted(grouped):
        chronological = sorted(grouped[bar_open], key=lambda item: item[0])
        values = [spread for _, spread in chronological]
        ordered = sorted(values)
        p95 = ordered[max(0, math.ceil(0.95 * len(ordered)) - 1)]
        rows.append({
            "symbol": symbol,
            "timeframe": timeframe.upper(),
            "bar_open_raw": bar_open,
            "point_size": point_size,
            "digits": digits,
            "tick_count": len(values),
            "first_tick_time_msc": chronological[0][0],
            "first_tick_spread_points": values[0],
            "last_tick_spread_points": values[-1],
            "spread_min_points": ordered[0],
            "spread_median_points": float(median(ordered)),
            "spread_average_points": round(sum(ordered) / len(ordered), 6),
            "spread_p95_points": p95,
            "spread_max_points": ordered[-1],
            "zero_spread_count": sum(value == 0 for value in values),
            "source": "MT5.copy_ticks_range",
        })
    return rows


class HistoricalTickSpreadStore:
    """Thread-safe SQLite store for aggregated per-bar tick spread statistics."""

    def __init__(self, database_path: str | None = None) -> None:
        configured = database_path or os.environ.get("LFT_TICK_SPREAD_DB")
        self.path = Path(configured) if configured else (
            Path(__file__).resolve().parents[2] / "data" / "historical_tick_spreads.sqlite3"
        )
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        with self._connect() as db:
            db.execute("""
                CREATE TABLE IF NOT EXISTS historical_tick_spreads (
                    symbol TEXT NOT NULL,
                    timeframe TEXT NOT NULL,
                    bar_open_raw INTEGER NOT NULL,
                    point_size TEXT NOT NULL,
                    digits INTEGER,
                    tick_count INTEGER NOT NULL,
                    first_tick_time_msc INTEGER,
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
            # Backward-compatible migration for databases created before the
            # first-tick timestamp was recorded. Existing rows remain NULL until
            # their source tick window is re-imported.
            columns = {
                row["name"] for row in db.execute(
                    "PRAGMA table_info(historical_tick_spreads)"
                ).fetchall()
            }
            if "first_tick_time_msc" not in columns:
                db.execute(
                    "ALTER TABLE historical_tick_spreads ADD COLUMN first_tick_time_msc INTEGER"
                )
            db.execute("""
                CREATE INDEX IF NOT EXISTS idx_tick_spreads_window
                ON historical_tick_spreads(symbol, timeframe, bar_open_raw)
            """)

    def _connect(self) -> sqlite3.Connection:
        db = sqlite3.connect(str(self.path), timeout=30)
        db.row_factory = sqlite3.Row
        return db

    def upsert_bars(self, rows: list[dict[str, Any]]) -> int:
        if not rows:
            return 0
        imported_at = datetime.now(timezone.utc).isoformat()
        sql = """
            INSERT INTO historical_tick_spreads (
                symbol,timeframe,bar_open_raw,point_size,digits,tick_count,
                first_tick_time_msc,first_tick_spread_points,last_tick_spread_points,
                spread_min_points,spread_median_points,spread_average_points,
                spread_p95_points,spread_max_points,zero_spread_count,source,imported_at_utc
            ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT(symbol,timeframe,bar_open_raw) DO UPDATE SET
                point_size=excluded.point_size,digits=excluded.digits,
                tick_count=excluded.tick_count,
                first_tick_time_msc=excluded.first_tick_time_msc,
                first_tick_spread_points=excluded.first_tick_spread_points,
                last_tick_spread_points=excluded.last_tick_spread_points,
                spread_min_points=excluded.spread_min_points,
                spread_median_points=excluded.spread_median_points,
                spread_average_points=excluded.spread_average_points,
                spread_p95_points=excluded.spread_p95_points,
                spread_max_points=excluded.spread_max_points,
                zero_spread_count=excluded.zero_spread_count,
                source=excluded.source,imported_at_utc=excluded.imported_at_utc
        """
        values = [(
            row["symbol"], row["timeframe"], row["bar_open_raw"], row["point_size"],
            row["digits"], row["tick_count"], row["first_tick_time_msc"],
            row["first_tick_spread_points"], row["last_tick_spread_points"],
            row["spread_min_points"],
            row["spread_median_points"], row["spread_average_points"],
            row["spread_p95_points"], row["spread_max_points"],
            row["zero_spread_count"], row["source"], imported_at,
        ) for row in rows]
        with self._lock, self._connect() as db:
            db.executemany(sql, values)
        return len(rows)

    def get_bars(
        self, symbol: str, timeframe: str, server_from: int, server_to: int,
    ) -> list[dict[str, Any]]:
        if server_to <= server_from:
            raise ValueError("server_to must be greater than server_from.")
        with self._lock, self._connect() as db:
            rows = db.execute("""
                SELECT * FROM historical_tick_spreads
                WHERE symbol=? AND timeframe=? AND bar_open_raw>=? AND bar_open_raw<?
                ORDER BY bar_open_raw
            """, (symbol, timeframe.upper(), server_from, server_to)).fetchall()
        return [dict(row) for row in rows]

    def close(self) -> None:
        """Compatibility hook; connections are scoped per operation."""
        return None
