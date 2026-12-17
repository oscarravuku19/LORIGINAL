-- Production trading lifecycle and immutable execution audit tables.
-- Trading remains disabled by default; this migration only provides durable storage.
CREATE SCHEMA IF NOT EXISTS strategies;
CREATE SCHEMA IF NOT EXISTS risk;
CREATE SCHEMA IF NOT EXISTS trading;
CREATE SCHEMA IF NOT EXISTS audit;

CREATE OR REPLACE FUNCTION audit.forbid_update_delete() RETURNS trigger
LANGUAGE plpgsql AS $function$
BEGIN
    RAISE EXCEPTION 'table %.% is append-only (% not allowed)', TG_TABLE_SCHEMA, TG_TABLE_NAME, TG_OP;
END $function$;

-- Compatibility guard: this lifecycle was historically installed under V10 in some
-- local databases. Accept either a clean database or the complete existing schema;
-- refuse a partially-created schema rather than silently masking drift.
DO $block$
DECLARE
    v_existing INTEGER;
    v_immutable_triggers INTEGER;
BEGIN
    SELECT COUNT(*) INTO v_existing
    FROM (VALUES
        ('strategies.scan_runs'),
        ('strategies.trade_candidates'),
        ('strategies.candidate_events'),
        ('risk.risk_decisions'),
        ('trading.execution_requests'),
        ('trading.execution_responses'),
        ('risk.kill_switch_events')
    ) AS expected(object_name)
    WHERE to_regclass(object_name) IS NOT NULL;

    IF v_existing NOT IN (0, 7) THEN
        RAISE EXCEPTION
            'V13 lifecycle compatibility check failed: found % of 7 expected tables; refusing partial schema',
            v_existing;
    END IF;

    IF v_existing = 7 THEN
        SELECT COUNT(*) INTO v_immutable_triggers
        FROM pg_trigger
        WHERE NOT tgisinternal
          AND (
            (tgrelid = 'strategies.candidate_events'::regclass AND tgname = 'trg_candidate_events_immutable') OR
            (tgrelid = 'risk.risk_decisions'::regclass AND tgname = 'trg_risk_decisions_immutable') OR
            (tgrelid = 'trading.execution_requests'::regclass AND tgname = 'trg_execution_requests_immutable') OR
            (tgrelid = 'trading.execution_responses'::regclass AND tgname = 'trg_execution_responses_immutable') OR
            (tgrelid = 'risk.kill_switch_events'::regclass AND tgname = 'trg_kill_switch_immutable')
          );

        IF v_immutable_triggers <> 5 THEN
            RAISE EXCEPTION
                'V13 lifecycle compatibility check failed: expected 5 immutable triggers, found %',
                v_immutable_triggers;
        END IF;
    END IF;
END $block$;

CREATE TABLE IF NOT EXISTS strategies.scan_runs (
    id UUID PRIMARY KEY,
    strategy_id VARCHAR(64) NOT NULL,
    trigger_type VARCHAR(16) NOT NULL CHECK (trigger_type IN ('SCHEDULED', 'MANUAL')),
    status VARCHAR(16) NOT NULL CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED', 'SKIPPED')),
    started_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,
    duration_ms BIGINT,
    symbols JSONB NOT NULL DEFAULT '[]'::jsonb,
    status_counts JSONB NOT NULL DEFAULT '{}'::jsonb,
    candidates_created INT NOT NULL DEFAULT 0,
    duplicates_skipped INT NOT NULL DEFAULT 0,
    expired INT NOT NULL DEFAULT 0,
    message TEXT
);
CREATE INDEX IF NOT EXISTS idx_scan_runs_started ON strategies.scan_runs (started_at DESC);

CREATE TABLE IF NOT EXISTS strategies.trade_candidates (
    id UUID PRIMARY KEY,
    strategy_id VARCHAR(64) NOT NULL,
    strategy_version VARCHAR(32) NOT NULL,
    strategy_parameters JSONB NOT NULL,
    symbol VARCHAR(20) NOT NULL,
    signal_timeframe VARCHAR(5) NOT NULL,
    signal_bar_open_utc TIMESTAMPTZ NOT NULL,
    signal_bar_close_utc TIMESTAMPTZ NOT NULL,
    signal_bar_raw BIGINT NOT NULL,
    direction VARCHAR(4) NOT NULL CHECK (direction IN ('BUY', 'SELL')),
    entry_reference NUMERIC(20,8) NOT NULL CHECK (entry_reference > 0),
    stop_loss NUMERIC(20,8) NOT NULL CHECK (stop_loss > 0),
    take_profit NUMERIC(20,8) NOT NULL CHECK (take_profit > 0),
    risk_reward NUMERIC(12,4),
    strategy_decision JSONB NOT NULL,
    state VARCHAR(24) NOT NULL CHECK (state IN ('CREATED', 'RISK_APPROVED', 'RISK_REJECTED',
        'EXECUTION_PENDING', 'EXECUTED', 'EXPIRED', 'FAILED', 'CANCELLED')),
    expires_at TIMESTAMPTZ NOT NULL,
    scan_run_id UUID REFERENCES strategies.scan_runs (id),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_candidate_signal UNIQUE (strategy_id, symbol, signal_timeframe, signal_bar_open_utc),
    CONSTRAINT chk_candidate_sides CHECK (
        (direction = 'BUY' AND stop_loss < entry_reference AND take_profit > entry_reference) OR
        (direction = 'SELL' AND stop_loss > entry_reference AND take_profit < entry_reference))
);
CREATE INDEX IF NOT EXISTS idx_candidates_state ON strategies.trade_candidates (state, created_at DESC);

CREATE TABLE IF NOT EXISTS strategies.candidate_events (
    id BIGSERIAL PRIMARY KEY,
    candidate_id UUID NOT NULL REFERENCES strategies.trade_candidates (id),
    seq INT NOT NULL,
    from_state VARCHAR(24),
    to_state VARCHAR(24) NOT NULL,
    reason TEXT NOT NULL,
    actor VARCHAR(64) NOT NULL,
    payload JSONB,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_candidate_event_seq UNIQUE (candidate_id, seq)
);
DO $block$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_trigger
        WHERE tgrelid = 'strategies.candidate_events'::regclass
          AND tgname = 'trg_candidate_events_immutable'
          AND NOT tgisinternal
    ) THEN
        EXECUTE 'CREATE TRIGGER trg_candidate_events_immutable BEFORE UPDATE OR DELETE ON strategies.candidate_events FOR EACH ROW EXECUTE FUNCTION audit.forbid_update_delete()';
    END IF;
END $block$;

CREATE TABLE IF NOT EXISTS risk.risk_decisions (
    id UUID PRIMARY KEY,
    candidate_id UUID REFERENCES strategies.trade_candidates (id),
    purpose VARCHAR(16) NOT NULL CHECK (purpose IN ('CANDIDATE', 'PRE_EXECUTION')),
    outcome VARCHAR(10) NOT NULL CHECK (outcome IN ('APPROVED', 'REJECTED')),
    symbol VARCHAR(20) NOT NULL,
    side VARCHAR(4),
    volume NUMERIC(20,8),
    risk_amount NUMERIC(20,8),
    risk_percent NUMERIC(12,6),
    reward_risk NUMERIC(12,4),
    account_currency VARCHAR(8),
    checks JSONB NOT NULL,
    reasons JSONB NOT NULL,
    parameters JSONB NOT NULL,
    evaluated_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_risk_decisions_created ON risk.risk_decisions (created_at DESC);
DO $block$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_trigger
        WHERE tgrelid = 'risk.risk_decisions'::regclass
          AND tgname = 'trg_risk_decisions_immutable'
          AND NOT tgisinternal
    ) THEN
        EXECUTE 'CREATE TRIGGER trg_risk_decisions_immutable BEFORE UPDATE OR DELETE ON risk.risk_decisions FOR EACH ROW EXECUTE FUNCTION audit.forbid_update_delete()';
    END IF;
END $block$;

CREATE TABLE IF NOT EXISTS trading.execution_requests (
    id UUID PRIMARY KEY,
    candidate_id UUID NOT NULL REFERENCES strategies.trade_candidates (id),
    risk_decision_id UUID NOT NULL REFERENCES risk.risk_decisions (id),
    client_order_id VARCHAR(24) NOT NULL UNIQUE,
    symbol VARCHAR(20) NOT NULL,
    side VARCHAR(4) NOT NULL,
    volume NUMERIC(20,8) NOT NULL CHECK (volume > 0),
    stop_loss NUMERIC(20,8) NOT NULL CHECK (stop_loss > 0),
    take_profit NUMERIC(20,8) NOT NULL CHECK (take_profit > 0),
    request JSONB NOT NULL,
    requested_by VARCHAR(64) NOT NULL,
    requested_at TIMESTAMPTZ NOT NULL
);
DO $block$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_trigger
        WHERE tgrelid = 'trading.execution_requests'::regclass
          AND tgname = 'trg_execution_requests_immutable'
          AND NOT tgisinternal
    ) THEN
        EXECUTE 'CREATE TRIGGER trg_execution_requests_immutable BEFORE UPDATE OR DELETE ON trading.execution_requests FOR EACH ROW EXECUTE FUNCTION audit.forbid_update_delete()';
    END IF;
END $block$;

CREATE TABLE IF NOT EXISTS trading.execution_responses (
    id BIGSERIAL PRIMARY KEY,
    execution_request_id UUID NOT NULL REFERENCES trading.execution_requests (id),
    source VARCHAR(16) NOT NULL CHECK (source IN ('SEND', 'LOOKUP', 'CLIENT_ERROR')),
    status VARCHAR(16) NOT NULL,
    retcode INT,
    response JSONB NOT NULL,
    received_at TIMESTAMPTZ NOT NULL
);
DO $block$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_trigger
        WHERE tgrelid = 'trading.execution_responses'::regclass
          AND tgname = 'trg_execution_responses_immutable'
          AND NOT tgisinternal
    ) THEN
        EXECUTE 'CREATE TRIGGER trg_execution_responses_immutable BEFORE UPDATE OR DELETE ON trading.execution_responses FOR EACH ROW EXECUTE FUNCTION audit.forbid_update_delete()';
    END IF;
END $block$;

CREATE TABLE IF NOT EXISTS risk.kill_switch_events (
    id BIGSERIAL PRIMARY KEY,
    engaged BOOLEAN NOT NULL,
    reason TEXT NOT NULL,
    actor VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL
);
DO $block$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_trigger
        WHERE tgrelid = 'risk.kill_switch_events'::regclass
          AND tgname = 'trg_kill_switch_immutable'
          AND NOT tgisinternal
    ) THEN
        EXECUTE 'CREATE TRIGGER trg_kill_switch_immutable BEFORE UPDATE OR DELETE ON risk.kill_switch_events FOR EACH ROW EXECUTE FUNCTION audit.forbid_update_delete()';
    END IF;
END $block$;
INSERT INTO risk.kill_switch_events (engaged, reason, actor, created_at)
SELECT TRUE, 'Initial state: engaged until an operator releases it.', 'V13', now()
WHERE NOT EXISTS (SELECT 1 FROM risk.kill_switch_events);
