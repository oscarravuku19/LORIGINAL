-- V14: S5 correction for the verified MetaQuotes-Demo EURUSD H1 legacy series.
-- The migration is a no-op on a fresh database with no legacy candles.
-- Raw broker timestamps are immutable; only open_time and conversion metadata change.

DO $$
DECLARE
    v_instrument_id UUID := 'ec19eb37-44fe-4242-b356-2efb3d85fead';
    v_rows BIGINT;
    v_legacy BIGINT;
    v_unique BIGINT;
    v_conflicts BIGINT;
    v_unaligned BIGINT;
    v_summer BIGINT;
    v_winter BIGINT;
    v_min_wall TIMESTAMP;
    v_max_wall TIMESTAMP;
BEGIN
    LOCK TABLE market.candles IN SHARE ROW EXCLUSIVE MODE;

    SELECT
        COUNT(*),
        COUNT(*) FILTER (
            WHERE broker_instrument_id = v_instrument_id
              AND timeframe = 'H1'
              AND time_status = 'LEGACY_SERVER_WALL'
        )
    INTO v_legacy, v_rows
    FROM market.candles
    WHERE time_status = 'LEGACY_SERVER_WALL';

    IF v_legacy = 0 THEN
        RAISE NOTICE 'V14 skipped: no legacy candles exist on this database';
        RETURN;
    END IF;

    IF v_legacy <> 877 OR v_rows <> 877 THEN
        RAISE EXCEPTION
            'V14 scope mismatch: total legacy rows %, expected target rows 877, found %',
            v_legacy, v_rows;
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM market.broker_instruments bi
        JOIN market.instruments i ON i.id = bi.instrument_id
        WHERE bi.id = v_instrument_id
          AND bi.broker_name = 'MyBroker'
          AND bi.broker_symbol = 'EURUSD'
          AND i.symbol = 'EURUSD'
    ) THEN
        RAISE EXCEPTION 'V14 scope mismatch: broker instrument mapping is not the verified EURUSD mapping';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM market.candles
        WHERE broker_instrument_id = v_instrument_id
          AND timeframe = 'H1'
          AND time_status = 'LEGACY_SERVER_WALL'
          AND (
              tz_rule_id IS NOT NULL
              OR server_time_raw <> EXTRACT(EPOCH FROM open_time)::BIGINT
          )
    ) THEN
        RAISE EXCEPTION 'V14 preflight: legacy raw timestamp integrity check failed';
    END IF;

    -- Europe/Athens 2026 DST transition hours: reject overlap and gap wall times.
    IF EXISTS (
        SELECT 1
        FROM market.candles
        WHERE broker_instrument_id = v_instrument_id
          AND timeframe = 'H1'
          AND time_status = 'LEGACY_SERVER_WALL'
          AND (
              (
                  (TO_TIMESTAMP(server_time_raw) AT TIME ZONE 'UTC')
                      >= TIMESTAMP '2026-10-25 03:00:00'
                  AND
                  (TO_TIMESTAMP(server_time_raw) AT TIME ZONE 'UTC')
                      < TIMESTAMP '2026-10-25 04:00:00'
              )
              OR
              (
                  (TO_TIMESTAMP(server_time_raw) AT TIME ZONE 'UTC')
                      >= TIMESTAMP '2026-03-29 03:00:00'
                  AND
                  (TO_TIMESTAMP(server_time_raw) AT TIME ZONE 'UTC')
                      < TIMESTAMP '2026-03-29 04:00:00'
              )
          )
    ) THEN
        RAISE EXCEPTION 'V14 preflight: DST gap or overlap timestamp found';
    END IF;

    SELECT
        COUNT(DISTINCT candidate_utc),
        MIN(wall_time),
        MAX(wall_time),
        COUNT(*) FILTER (
            WHERE wall_time - (candidate_utc AT TIME ZONE 'UTC') = INTERVAL '3 hours'
        ),
        COUNT(*) FILTER (
            WHERE wall_time - (candidate_utc AT TIME ZONE 'UTC') = INTERVAL '2 hours'
        ),
        COUNT(*) FILTER (
            WHERE EXTRACT(EPOCH FROM candidate_utc)::BIGINT % 3600 <> 0
        )
    INTO v_unique, v_min_wall, v_max_wall, v_summer, v_winter, v_unaligned
    FROM (
        SELECT
            TO_TIMESTAMP(server_time_raw) AT TIME ZONE 'UTC' AS wall_time,
            (TO_TIMESTAMP(server_time_raw) AT TIME ZONE 'UTC')
                AT TIME ZONE 'Europe/Athens' AS candidate_utc
        FROM market.candles
        WHERE broker_instrument_id = v_instrument_id
          AND timeframe = 'H1'
          AND time_status = 'LEGACY_SERVER_WALL'
    ) candidates;

    IF v_unique <> 877
       OR v_summer <> 200
       OR v_winter <> 677
       OR v_unaligned <> 0
       OR v_min_wall <> TIMESTAMP '2026-09-18 17:00:00'
       OR v_max_wall <> TIMESTAMP '2026-12-04 23:00:00' THEN
        RAISE EXCEPTION
            'V14 preflight mismatch: unique %, summer %, winter %, unaligned %, range % to %',
            v_unique, v_summer, v_winter, v_unaligned, v_min_wall, v_max_wall;
    END IF;

    SELECT COUNT(*)
    INTO v_conflicts
    FROM market.candles legacy
    JOIN market.candles existing
      ON existing.broker_instrument_id = legacy.broker_instrument_id
     AND existing.timeframe = legacy.timeframe
     AND existing.open_time =
         (TO_TIMESTAMP(legacy.server_time_raw) AT TIME ZONE 'UTC')
             AT TIME ZONE 'Europe/Athens'
     AND existing.time_status = 'UTC_CONVERTED'
    WHERE legacy.broker_instrument_id = v_instrument_id
      AND legacy.timeframe = 'H1'
      AND legacy.time_status = 'LEGACY_SERVER_WALL';

    IF v_conflicts <> 0 THEN
        RAISE EXCEPTION 'V14 preflight: % existing UTC candle conflicts', v_conflicts;
    END IF;

    UPDATE market.candles
       SET open_time =
               (TO_TIMESTAMP(server_time_raw) AT TIME ZONE 'UTC')
                   AT TIME ZONE 'Europe/Athens',
           tz_rule_id = 'MQDEMO-EET-EU-v1',
           time_status = 'UTC_CONVERTED'
     WHERE broker_instrument_id = v_instrument_id
       AND timeframe = 'H1'
       AND time_status = 'LEGACY_SERVER_WALL';

    GET DIAGNOSTICS v_rows = ROW_COUNT;

    IF v_rows <> 877 THEN
        RAISE EXCEPTION 'V14 update mismatch: updated %, expected 877', v_rows;
    END IF;

    IF (
        SELECT COUNT(*)
        FROM market.candles
        WHERE broker_instrument_id = v_instrument_id
          AND timeframe = 'H1'
          AND time_status = 'UTC_CONVERTED'
          AND tz_rule_id = 'MQDEMO-EET-EU-v1'
    ) <> 877 THEN
        RAISE EXCEPTION 'V14 post-check: converted row count mismatch';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM market.candles
        WHERE broker_instrument_id = v_instrument_id
          AND timeframe = 'H1'
          AND time_status = 'UTC_CONVERTED'
          AND tz_rule_id = 'MQDEMO-EET-EU-v1'
          AND open_time <>
              (TO_TIMESTAMP(server_time_raw) AT TIME ZONE 'UTC')
                  AT TIME ZONE 'Europe/Athens'
    ) THEN
        RAISE EXCEPTION 'V14 post-check: converted timestamp mismatch';
    END IF;

    RAISE NOTICE 'V14 S5 correction successful: % EURUSD H1 candles converted', v_rows;
END $$;
