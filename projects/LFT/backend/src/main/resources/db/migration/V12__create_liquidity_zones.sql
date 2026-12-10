CREATE TABLE analytics.liquidity_zones (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    instrument_id UUID NOT NULL REFERENCES market.instruments(id),
    timeframe VARCHAR(5) NOT NULL,
    zone_type VARCHAR(12) NOT NULL CHECK (zone_type IN ('EQUAL_HIGHS', 'EQUAL_LOWS')),
    level_price NUMERIC(20,8) NOT NULL,
    zone_low NUMERIC(20,8) NOT NULL,
    zone_high NUMERIC(20,8) NOT NULL,
    tolerance NUMERIC(20,8) NOT NULL,
    touch_count INTEGER NOT NULL CHECK (touch_count >= 2),
    first_seen_at TIMESTAMPTZ NOT NULL,
    last_seen_at TIMESTAMPTZ NOT NULL,
    computed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_liquidity_zone_range CHECK (zone_high > zone_low),
    CONSTRAINT uq_liquidity_zone_anchor UNIQUE (instrument_id, timeframe, zone_type, first_seen_at)
);
CREATE INDEX idx_liquidity_zone_lookup
    ON analytics.liquidity_zones(instrument_id, timeframe, first_seen_at DESC);
COMMENT ON TABLE analytics.liquidity_zones IS
    'Equal-high and equal-low liquidity pools derived from confirmed swing pivots; descriptive analysis only.';
