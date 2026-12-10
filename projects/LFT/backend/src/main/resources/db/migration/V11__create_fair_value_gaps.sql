CREATE TABLE analytics.fair_value_gaps (
    id                 UUID          PRIMARY KEY DEFAULT gen_random_uuid(),
    instrument_id      UUID          NOT NULL REFERENCES market.instruments(id),
    timeframe          VARCHAR(5)    NOT NULL,
    direction          VARCHAR(7)    NOT NULL,
    lower_price        NUMERIC(20,8) NOT NULL,
    upper_price        NUMERIC(20,8) NOT NULL,
    gap_size           NUMERIC(20,8) NOT NULL,
    first_candle_time  TIMESTAMPTZ   NOT NULL,
    formation_time     TIMESTAMPTZ   NOT NULL,
    mitigation_time    TIMESTAMPTZ,
    status             VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE',
    computed_at        TIMESTAMPTZ   NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_fvg_direction
        CHECK (direction IN ('BULLISH', 'BEARISH')),
    CONSTRAINT chk_fvg_status
        CHECK (status IN ('ACTIVE', 'PARTIALLY_FILLED', 'FILLED')),
    CONSTRAINT chk_fvg_price_range
        CHECK (upper_price > lower_price),
    CONSTRAINT uq_fvg_formation
        UNIQUE (instrument_id, timeframe, formation_time)
);

CREATE INDEX idx_fvg_lookup
    ON analytics.fair_value_gaps(instrument_id, timeframe, formation_time DESC);

COMMENT ON TABLE analytics.fair_value_gaps IS
    'Three-candle Fair Value Gaps and their subsequent mitigation lifecycle.';