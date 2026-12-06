-- market.backfill_jobs: tracks historical candle backfill operations
--
-- Each row represents a single backfill request for a specific
-- broker instrument + timeframe over a date range.
-- A job walks the date range in batches and can be resumed after interruption.

CREATE TABLE market.backfill_jobs (
    id                   UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    broker_instrument_id UUID         NOT NULL REFERENCES market.broker_instruments(id),
    timeframe            VARCHAR(5)   NOT NULL,
    requested_from       TIMESTAMPTZ  NOT NULL,
    requested_to         TIMESTAMPTZ  NOT NULL,
    batch_size           INTEGER      NOT NULL DEFAULT 1000,

    -- Lifecycle
    status               VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
        -- PENDING, RUNNING, COMPLETED, FAILED, CANCELLED
    started_at           TIMESTAMPTZ,
    completed_at         TIMESTAMPTZ,
    error_message        TEXT,

    -- Progress
    cursor_time          TIMESTAMPTZ,  -- next batch will start from here (resume point)
    total_fetched        INTEGER      NOT NULL DEFAULT 0,
    total_persisted      INTEGER      NOT NULL DEFAULT 0,
    batches_completed    INTEGER      NOT NULL DEFAULT 0,

    created_at           TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_backfill_dates CHECK (requested_to > requested_from),
    CONSTRAINT chk_backfill_status
        CHECK (status IN ('PENDING','RUNNING','COMPLETED','FAILED','CANCELLED'))
);

CREATE INDEX idx_backfill_jobs_broker_instrument_tf
    ON market.backfill_jobs(broker_instrument_id, timeframe);

CREATE INDEX idx_backfill_jobs_status
    ON market.backfill_jobs(status);

CREATE TRIGGER trg_backfill_jobs_updated_at
    BEFORE UPDATE ON market.backfill_jobs
    FOR EACH ROW EXECUTE FUNCTION accounts.set_updated_at();

COMMENT ON TABLE market.backfill_jobs IS
    'Tracks historical candle backfill operations. '
    'cursor_time is the resume point for interrupted jobs.';
