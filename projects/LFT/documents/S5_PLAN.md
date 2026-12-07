# S5 — Correction of legacy candle times (plan + lft_test demonstration)

Status: **plan only. Nothing has been committed to any database.** The demonstration below ran on `lft_test`
inside `BEGIN … ROLLBACK`; `lft_db` was not touched (not even read) by this work.

Owner: worker D (data reliability). Execution of S5 against `lft_db` needs explicit approval by the
integration owner and the user, plus a fresh backup (step 0).

## 1. Problem

`market.candles` rows labelled `time_status = 'LEGACY_SERVER_WALL'` (877 EURUSD H1 rows, the only legacy rows in
`lft_db` and in `lft_test`) store the MT5 broker server wall clock in `open_time` as if it were UTC.
True UTC is 2 h earlier (EET, winter) or 3 h earlier (EEST, summer). V9 preserved the raw value in
`server_time_raw` and made `uq_candle` `DEFERRABLE INITIALLY IMMEDIATE`, so one UPDATE can move every bar.

## 2. Rule

`MQDEMO-EET-EU-v1`: server wall clock = `Europe/Athens` (EET/EEST, EU switch dates).
Java `BrokerTimeConverter.toUtc(raw)` is strict: wall-clock times in a DST gap or overlap are rejected.
PostgreSQL equivalent used in SQL:

```sql
((to_timestamp(server_time_raw) AT TIME ZONE 'UTC') AT TIME ZONE 'Europe/Athens')
```

`to_timestamp(raw) AT TIME ZONE 'UTC'` gives the naive wall clock; `… AT TIME ZONE 'Europe/Athens'` interprets
it in the broker zone. PostgreSQL silently resolves gaps and overlaps (it does not raise), so the plan
runs an explicit precondition that no row is in a gap/overlap (step 1c); the Java rule is the reference.

Evidence: winter +2 h verified live (Phase 0). Summer +3 h and the EU switch dates are inferred from history
(see `DATA_RELIABILITY.md` §3, which adds 2015–2026 weekly open/close and rollover evidence for all
transitions). Converted rows carry `tz_rule_id = 'MQDEMO-EET-EU-v1'`, so a later rule version can find them.

## 3. Steps (production run; each step is a gate)

| # | Step | Gate (abort if false) |
|---|------|-----------------------|
| 0 | Stop the Java backend (no ingestion/backfill during S5). `pg_dump -Fc lft_db` to a dated file; `pg_restore --list` succeeds. Record the baseline hashes (§5). | dump restorable; backend stopped |
| 1a | Counts by `time_status`, timeframe, instrument. | only expected rows are legacy (877 EURUSD H1) |
| 1b | Legacy rows: `server_time_raw = epoch(open_time)` and `tz_rule_id IS NULL`. | 0 mismatches |
| 1c | No legacy raw time in a DST gap/overlap (PostgreSQL check below) **and** the Java rule (offline file from `BrokerTimeConverter`) refuses 0 rows. | 0 gap, 0 overlap, 0 refused |
| 1d | Independent MT5 reference export (raw, OHLC, tick volume) for the legacy range. | every DB raw exists in MT5 with identical OHLC and tick volume |
| 2 | One transaction: the UPDATE (§4), sync recompute, analytics delete, post-checks. | all §5 checks pass, else `ROLLBACK` |
| 3 | `COMMIT`. Re-run §5 outside the transaction. | identical to the in-transaction results |
| 4 | Start the backend; recompute analytics (§6); run the strategy scan smoke test. | analytics rows exist only for UTC labels |

### 1c precondition SQL

```sql
SELECT count(*) FILTER (WHERE n_valid = 0) AS dst_gap_rows,
       count(*) FILTER (WHERE n_valid = 2) AS dst_overlap_rows
  FROM (SELECT (SELECT count(*) FROM (VALUES (7200),(10800)) o(s)
                 WHERE (to_timestamp(c.server_time_raw - o.s) AT TIME ZONE 'Europe/Athens')
                     = (to_timestamp(c.server_time_raw) AT TIME ZONE 'UTC')) AS n_valid
          FROM market.candles c WHERE c.time_status = 'LEGACY_SERVER_WALL') x;
```

(A wall time is valid for an offset when converting `raw − offset` back to Athens wall clock gives the same wall time;
0 valid offsets = gap, 2 = overlap.)

## 4. The correction (single transaction)

```sql
BEGIN;
SET LOCAL lock_timeout = '5s';
LOCK TABLE market.candles IN SHARE ROW EXCLUSIVE MODE;   -- no concurrent writers

UPDATE market.candles
   SET open_time   = ((to_timestamp(server_time_raw) AT TIME ZONE 'UTC') AT TIME ZONE 'Europe/Athens'),
       tz_rule_id  = 'MQDEMO-EET-EU-v1',
       time_status = 'UTC_CONVERTED'
 WHERE time_status = 'LEGACY_SERVER_WALL';
-- uq_candle (DEFERRABLE INITIALLY IMMEDIATE) is checked at the end of the statement, so bars that
-- temporarily collide with a neighbour's old label do not fail. chk_candle_time_consistency
-- enforces offset in {multiples of 900 s, |offset| <= 14 h} and a non-null rule id.

UPDATE market.market_data_sync s
   SET last_candle_time = (SELECT max(c.open_time) FROM market.candles c
                            WHERE c.broker_instrument_id = s.broker_instrument_id AND c.timeframe = s.timeframe)
 WHERE s.timeframe = 'H1';     -- only syncs whose candles were legacy (H1 in both databases)

-- analytics: legacy-labelled derived rows are deleted, not shifted (see §6)
DELETE FROM analytics.indicator_results        WHERE timeframe = 'H1';
DELETE FROM analytics.market_classifications   WHERE timeframe = 'H1';
DELETE FROM analytics.swing_points             WHERE timeframe = 'H1';
DELETE FROM analytics.support_resistance_levels WHERE timeframe = 'H1';
-- (scope the DELETEs with the exact instrument/timeframe pairs that were legacy; confirm in 1a
--  that analytics only exist for those pairs. If other analytics exist they were computed from
--  UTC data and must be kept.)

-- §5 post-checks here; ROLLBACK on any failure
COMMIT;
```

`server_time_raw` is never changed (it is the authoritative broker value; `uq_candle_raw` keeps it unique).
`backfill_jobs` are **not** modified: they are an audit trail whose `requested_from/to` and `cursor_time` were
written in legacy labels. They are completed jobs; nothing resumes from them. Document this in the run log.
New backfills (S4 code) take UTC bounds and convert them with the rule.

## 5. Validation (all inside the transaction, repeated after COMMIT)

1. Row count unchanged; ids unchanged (`md5(string_agg(id, ',' ORDER BY id))`).
2. OHLCV unchanged: `md5(string_agg(id|open|high|low|close|tick_volume ORDER BY id))`.
3. `md5(string_agg(id|epoch(open_time)))` **changes** (proves the UPDATE happened).
4. No `LEGACY_SERVER_WALL` rows left; offsets `server_time_raw − epoch(open_time)` ∈ {7200, 10800} only.
5. Offset switch points match the rule: +3 h up to the last bar before 2026-10-25 01:00 UTC, +2 h after.
6. 0 duplicates on `(broker_instrument_id, timeframe, open_time)` and on `server_time_raw`.
7. Independent comparison: for every converted row, the MT5 bar with the same raw exists with equal OHLC and tick volume,
   and the UTC computed by **Java** `BrokerTimeConverter.toUtc(raw)` (offline file) equals PostgreSQL's `open_time`.
8. `market_data_sync.last_candle_time = max(open_time)` per (instrument, timeframe).
9. Analytics for the corrected pairs: 0 rows (to be recomputed in step 4).

## 6. Analytics recompute strategy

Indicator values, classifications, swing points and S/R levels are functions of the bar **sequence**, not of the
labels. The bar sequence does not change (same rows, same order, same OHLC), so values computed from it are
numerically the same — but their `candle_time` keys are legacy labels. Shifting them is rejected because:

* the shift is per row (+2 h or +3 h); a key shifted by the wrong offset would point at the wrong bar silently;
* 71 indicator rows, 8 classifications and 1 swing point already have no matching legacy candle today (they were
  computed from MT5 data that is not in the table, or from an older candle set), so "shift" cannot be verified for them;
* S/R levels store `first_seen_at/last_seen_at` ranges that would need the same per-row offset.

Decision: **DELETE + recompute** the H1 analytics for the corrected instrument with the existing analysis endpoint
(`/api/v1/analysis/**`) after COMMIT. Recompute is deterministic and uses the corrected UTC candles. If the recompute
fails, the analytics tables are simply empty for that pair (the strategy engine does not read them; it computes from
live MT5 bars), so the failure mode is "no stored analytics", never "wrong analytics".

## 7. Rollback

* Before COMMIT: `ROLLBACK` (any failed gate).
* After COMMIT, before new data: the inverse is exact because `server_time_raw` is untouched:

```sql
BEGIN;
UPDATE market.candles
   SET open_time = to_timestamp(server_time_raw), tz_rule_id = NULL, time_status = 'LEGACY_SERVER_WALL'
 WHERE tz_rule_id = 'MQDEMO-EET-EU-v1' AND id = ANY(:ids_converted_by_s5);   -- id list saved in step 2
UPDATE market.market_data_sync SET last_candle_time = :saved_value WHERE id = :sync_id;
COMMIT;
```

  (the id list must be saved because S4 rows are also `UTC_CONVERTED` with the same rule id and must not be reverted).
* Last resort: `pg_restore` of the step-0 dump into a fresh database and swap.

## 8. Rule-sensitive week 2026-10-26 … 10-30

100 legacy H1 rows (raw wall 2026-10-26 20:00 … 2026-10-30 23:00, Mon–Fri after the EU switch on Sunday 2026-10-25)
are converted with +2 h by the rule. In this week the US is still on DST (US switch 2026-11-01), so it is a
US-DST / EU-standard mismatch week, the case where a broker that follows New York close would differ from EU dates.

Evidence (DATA_RELIABILITY.md §3): for every EU-autumn mismatch week 2015–2025 in MT5 history, the weekly open and
the daily rollover moved with the **EU** date, consistent with the rule; no week showed New-York-aligned behaviour.
The 2026 week itself shows the same pattern in MT5 history. This is historical evidence, not a live check.

Options:

| Option | Effect | Risk |
|---|---|---|
| A (recommended) | Convert with the rule (+2 h), same as all other rows. | If the broker actually used +3 h that week, 100 bars are 1 h early. Bounded, documented, rule id recorded. |
| B | Convert, but flag the 100 rows in a run-log table / comment for review. | Same as A plus bookkeeping; no schema change needed (ids listed in the run log). |
| C | Exclude the 100 rows from S5 (stay LEGACY). | Mixed conventions in one series; every reader must handle both. Not recommended. |
| D | Delete them and re-ingest from MT5 with the S4 path. | Same conversion as A (S4 uses the same rule), so no gain. |

Recommendation: **A, with B's run-log listing** (ids and raw values). A live check in the next mismatch window
(2027-03-14 … 03-28: US DST, EU standard; server must stay +2) will confirm or refute the rule; if refuted, a new
rule id is introduced and the flagged rows are reconverted from `server_time_raw`.

## 9. Demonstration on lft_test (BEGIN … ROLLBACK)

Script: `%TEMP%\d_s5_demo.sql` (run through `%TEMP%\d_psql.ps1`, password from `LFT_DB_PASSWORD`, never printed).
Inputs: `%TEMP%\d_mt5_h1.csv` (MT5 EURUSD H1 raw window 1789750800 … 1796425200, 1327 bars, exported read-only
with `%TEMP%\d_s5_export.py`) and `%TEMP%\d_java_utc.csv` (the same raws converted by the compiled Java
`BrokerTimeConverter`, `%TEMP%\D5JavaRule.java`, rule MQDEMO-EET-EU-v1, JVM tzdb 2026f). Session time zone UTC.

### Baseline (before BEGIN)

| Item | Value |
|---|---|
| candles total | 1178 (877 LEGACY_SERVER_WALL EURUSD H1, 13 M15 + 288 M5 UTC_CONVERTED) |
| full-table hash `md5(string_agg(c::text ORDER BY id))` | `d5e39a4fd03209a08f31e30c20d561ab` |
| EURUSD H1 `md5(id\|epoch(open_time))` | `ba1c511eee1f2ac3bce19d57346b2231` |
| EURUSD H1 `md5(id\|O\|H\|L\|C\|tick_volume)` | `3b7ec2f8756c6487dbcc64d065536f72` |
| analytics | indicator_results 3647, market_classifications 472, swing_points 59, support_resistance_levels 16 |
| market_data_sync / backfill_jobs | 3 / 5 |

### Inside the transaction

| Check | Result |
|---|---|
| preconditions | 877 legacy rows, raw mismatch 0, rule id set 0; DST gap 0, overlap 0; Java refused 0 |
| UPDATE | `UPDATE 877`; afterwards 1178 rows, all UTC_CONVERTED |
| ids / OHLCV hashes | unchanged (true / true) |
| `md5(id\|epoch(open_time))` | changed → `ced5bdc62cf251cb1e32c059880b6fc5` |
| offset distribution | +7200 s: **677** rows (UTC 2026-10-26 18:00 … 2026-12-04 21:00); +10800 s: **200** rows (UTC 2026-09-18 14:00 … 2026-09-30 21:00) |
| duplicates | 0 on open_time, 0 on raw |
| constraint-equivalent check | 0 bad rows |
| vs MT5 | 877/877 raws found in MT5; OHLC mismatches 0; tick-volume mismatches 0 |
| Java rule vs PostgreSQL tzdb | 877/877 compared; UTC mismatches 0; offset mismatches 0 |
| MT5 bars in the range missing from the DB | 450 (the known gaps: wall 2026-10-01 … 10-26 and 2026-11-05 05:00 … 11-06 03:00) |
| rule-sensitive week | 100 rows, all +7200 s (UTC 2026-10-26 18:00 … 10-30 21:00) |
| market_data_sync H1 | `2026-12-04 23:00Z` → `2026-12-04 21:00Z` (M15, M5 unchanged) |
| analytics without a matching candle after the fix | indicator 71, classifications 8, swing 1, S/R 0 (by `first_seen_at`) — irrelevant under DELETE + recompute |
| backfill_jobs | 5 rows inspected, unchanged |

### After ROLLBACK

| Check | Result |
|---|---|
| candles total | 1178 |
| full-table hash | equal to baseline (**true**) |
| status split | 877 LEGACY / 301 UTC_CONVERTED |
| EURUSD H1 id\|epoch and OHLCV hashes | equal to baseline (true / true) |
| market_data_sync H1 | `2026-12-04 23:00Z` (restored) |
| sessions idle in transaction | 0 |

Conclusion: the single-UPDATE design works with the deferrable `uq_candle`, conversion is identical in Java and
PostgreSQL for all 877 rows, every row matches MT5 by raw time and OHLCV, and the rollback leaves `lft_test` unchanged.

## 10. Open items before running on lft_db

1. Approval of option A/B for the rule-sensitive week.
2. Re-run §9 against a fresh restore of `lft_db` (lft_test is a copy of it, but confirm the 877 rows/hash match).
3. Fill the known gaps afterwards with the S4 backfill (UTC_CONVERTED rows), **not** as part of S5.
4. Recompute analytics (§6) and confirm with the integration owner that nothing reads the old analytics keys.
