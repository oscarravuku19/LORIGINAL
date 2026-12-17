-- Confirmed market-structure breaks emitted by the Python analysis service.
-- These events are analytical annotations only and never trigger order execution.
CREATE TABLE analytics.structure_events (
    id                UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    instrument_id     UUID          NOT NULL REFERENCES market.instruments(id),
    timeframe         VARCHAR(5)    NOT NULL,
    event_type        VARCHAR(5)    NOT NULL,
    direction         VARCHAR(7)    NOT NULL,
    level_price       NUMERIC(20,8) NOT NULL,
    pivot_time        TIMESTAMPTZ   NOT NULL,
    confirmation_time TIMESTAMPTZ   NOT NULL,
    break_time        TIMESTAMPTZ   NOT NULL,
    close_price       NUMERIC(20,8) NOT NULL,
    description       VARCHAR(500)  NOT NULL,
    computed_at       TIMESTAMPTZ   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_structure_event_type CHECK (event_type IN ('BOS','CHOCH')),
    CONSTRAINT chk_structure_event_direction CHECK (direction IN ('BULLISH','BEARISH')),
    CONSTRAINT uq_structure_event
        UNIQUE (instrument_id, timeframe, event_type, direction, pivot_time, break_time)
);

CREATE INDEX idx_structure_events_lookup
    ON analytics.structure_events(instrument_id, timeframe, break_time DESC);

COMMENT ON TABLE analytics.structure_events IS
    'Confirmed BOS and CHOCH events from market structure analysis. Informational only; no execution side effects.';