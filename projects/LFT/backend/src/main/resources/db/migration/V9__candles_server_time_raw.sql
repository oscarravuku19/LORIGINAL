-- =============================================================================
-- V9: preserve the broker raw time of every candle (S3, approved design).
--
-- * open_time is NOT modified. Existing rows are labelled LEGACY_SERVER_WALL:
--   their open_time is the MT5 server wall clock stored as if it were UTC.
-- * New rows written by S4 are UTC_CONVERTED: open_time is true UTC, derived
--   from server_time_raw with the broker time rule named in tz_rule_id.
-- * server_time_raw and time_status are NOT NULL without defaults, so any writer
--   that does not set them fails instead of silently mixing conventions.
-- * uq_candle becomes DEFERRABLE INITIALLY IMMEDIATE (checked at end of statement)
--   so the later S5 correction can shift consecutive bars in one UPDATE.
-- * Flyway runs this file in one transaction: any RAISE rolls back everything.
-- =============================================================================

-- 1. Preflight: refuse to run on rows that cannot be classified.
DO $$
DECLARE n bigint;
BEGIN
    SELECT count(*) INTO n FROM market.candles
     WHERE extract(epoch FROM open_time) <> trunc(extract(epoch FROM open_time));
    IF n > 0 THEN RAISE EXCEPTION 'V9 preflight: % candles have fractional-second open_time', n; END IF;

    SELECT count(*) INTO n FROM market.candles
     WHERE timeframe NOT IN ('M1','M5','M15','M30','H1','H4','D1','W1','MN1');
    IF n > 0 THEN RAISE EXCEPTION 'V9 preflight: % candles have an unknown timeframe', n; END IF;

    SELECT count(*) INTO n FROM market.candles
     WHERE (extract(epoch FROM open_time)::bigint) %
           CASE timeframe WHEN 'M1' THEN 60 WHEN 'M5' THEN 300 WHEN 'M15' THEN 900
                          WHEN 'M30' THEN 1800 WHEN 'H1' THEN 3600 WHEN 'H4' THEN 14400
                          WHEN 'D1' THEN 86400 ELSE 1 END <> 0;
    IF n > 0 THEN RAISE EXCEPTION 'V9 preflight: % candles are not aligned to their timeframe', n; END IF;

    SELECT count(*) INTO n FROM market.candles
     WHERE open_time < TIMESTAMPTZ '2000-01-01 00:00:00+00' OR open_time > now() + interval '7 days';
    IF n > 0 THEN RAISE EXCEPTION 'V9 preflight: % candles are outside the plausible time range', n; END IF;

    SELECT count(*) INTO n FROM (
        SELECT 1 FROM market.candles
         GROUP BY broker_instrument_id, timeframe, extract(epoch FROM open_time)::bigint
        HAVING count(*) > 1) d;
    IF n > 0 THEN RAISE EXCEPTION 'V9 preflight: % duplicate raw times found', n; END IF;
END $$;

-- 2. New columns, no defaults.
ALTER TABLE market.candles
    ADD COLUMN server_time_raw BIGINT,
    ADD COLUMN tz_rule_id      VARCHAR(64),
    ADD COLUMN time_status     VARCHAR(32);

-- 3. Backfill from the values exactly as stored today.
UPDATE market.candles
   SET server_time_raw = extract(epoch FROM open_time)::bigint,
       time_status     = 'LEGACY_SERVER_WALL';

-- 4. Post-check before tightening.
DO $$
DECLARE n bigint;
BEGIN
    SELECT count(*) INTO n FROM market.candles
     WHERE server_time_raw IS NULL OR time_status IS NULL
        OR server_time_raw <> extract(epoch FROM open_time)::bigint;
    IF n > 0 THEN RAISE EXCEPTION 'V9: % rows not backfilled correctly', n; END IF;
END $$;

ALTER TABLE market.candles
    ALTER COLUMN server_time_raw SET NOT NULL,
    ALTER COLUMN time_status     SET NOT NULL;

-- 5. Invariants.
ALTER TABLE market.candles
    ADD CONSTRAINT chk_candle_time_status
        CHECK (time_status IN ('LEGACY_SERVER_WALL', 'UTC_CONVERTED')),
    ADD CONSTRAINT chk_candle_time_consistency CHECK (
        (time_status = 'LEGACY_SERVER_WALL'
            AND tz_rule_id IS NULL
            AND server_time_raw = extract(epoch FROM open_time)::bigint)
     OR (time_status = 'UTC_CONVERTED'
            AND tz_rule_id IS NOT NULL
            AND abs(server_time_raw - extract(epoch FROM open_time)::bigint) <= 50400
            AND (server_time_raw - extract(epoch FROM open_time)::bigint) % 900 = 0));

-- 6. uq_candle becomes deferrable. ALTER CONSTRAINT cannot change the
--    deferrability of a UNIQUE constraint (foreign keys only), so drop and re-add.
ALTER TABLE market.candles DROP CONSTRAINT uq_candle;
ALTER TABLE market.candles
    ADD CONSTRAINT uq_candle UNIQUE (broker_instrument_id, timeframe, open_time)
        DEFERRABLE INITIALLY IMMEDIATE;

-- 7. Raw-domain uniqueness. server_time_raw is never changed after insert.
ALTER TABLE market.candles
    ADD CONSTRAINT uq_candle_raw UNIQUE (broker_instrument_id, timeframe, server_time_raw);

COMMENT ON COLUMN market.candles.server_time_raw IS
    'MT5 bar time as returned by the broker (server wall-clock seconds). Never modified after insert.';
COMMENT ON COLUMN market.candles.time_status IS
    'LEGACY_SERVER_WALL: open_time is the server wall clock labelled UTC. UTC_CONVERTED: open_time is true UTC via tz_rule_id.';
COMMENT ON COLUMN market.candles.tz_rule_id IS
    'Broker time rule used for the conversion (e.g. MQDEMO-EET-EU-v1). NULL for legacy rows.';
