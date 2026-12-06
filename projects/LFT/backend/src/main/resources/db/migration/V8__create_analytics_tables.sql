-- Phase 3: Market Analysis Engine
-- All tables in the analytics schema.
-- Calculations are performed by the Python service and results persisted here.
-- Raw candle data remains in market.candles; this schema stores derived values.

-- ── analytics.indicator_results ───────────────────────────────────────────────
-- Stores computed indicator values per candle timestamp.
-- One row per (instrument_id, timeframe, candle_time, indicator_name, period).
-- Multiple periods of the same indicator (e.g. EMA-20, EMA-50, EMA-200) have
-- separate rows distinguished by indicator_period.
CREATE TABLE analytics.indicator_results (
    id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    instrument_id    UUID         NOT NULL REFERENCES market.instruments(id),
    timeframe        VARCHAR(5)   NOT NULL,
    candle_time      TIMESTAMPTZ  NOT NULL,
    indicator_name   VARCHAR(20)  NOT NULL,  -- EMA, RSI, ATR, ADX, DI_PLUS, DI_MINUS
    indicator_period INTEGER      NOT NULL,
    value            NUMERIC(30,10) NOT NULL,
    computed_at      TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_indicator_result
        UNIQUE (instrument_id, timeframe, candle_time, indicator_name, indicator_period)
);

CREATE INDEX idx_indicator_results_lookup
    ON analytics.indicator_results(instrument_id, timeframe, indicator_name, indicator_period, candle_time DESC);

COMMENT ON TABLE analytics.indicator_results IS
    'Computed technical indicator values. '
    'Unique on (instrument_id, timeframe, candle_time, indicator_name, indicator_period). '
    'Calculations are deterministic — same candle data always produces the same value.';

-- ── analytics.market_classifications ──────────────────────────────────────────
-- Stores trend and volatility classification per candle timestamp.
-- Derived from indicator values; one row per (instrument, timeframe, candle_time).
CREATE TABLE analytics.market_classifications (
    id                   UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    instrument_id        UUID        NOT NULL REFERENCES market.instruments(id),
    timeframe            VARCHAR(5)  NOT NULL,
    candle_time          TIMESTAMPTZ NOT NULL,
    trend_direction      VARCHAR(10) NOT NULL,   -- BULLISH, BEARISH, SIDEWAYS
    trend_strength       VARCHAR(10) NOT NULL,   -- STRONG, MODERATE, WEAK
    volatility_regime    VARCHAR(10) NOT NULL,   -- HIGH, MEDIUM, LOW
    adx_value            NUMERIC(10,4),
    atr_value            NUMERIC(20,8),
    atr_percent          NUMERIC(10,4),          -- ATR as % of close price
    computed_at          TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_market_classification
        UNIQUE (instrument_id, timeframe, candle_time),
    CONSTRAINT chk_trend_direction
        CHECK (trend_direction IN ('BULLISH','BEARISH','SIDEWAYS')),
    CONSTRAINT chk_trend_strength
        CHECK (trend_strength IN ('STRONG','MODERATE','WEAK')),
    CONSTRAINT chk_volatility_regime
        CHECK (volatility_regime IN ('HIGH','MEDIUM','LOW'))
);

CREATE INDEX idx_market_classifications_lookup
    ON analytics.market_classifications(instrument_id, timeframe, candle_time DESC);

-- ── analytics.swing_points ────────────────────────────────────────────────────
-- Swing highs and lows detected using a configurable lookback window.
-- A swing high at time T means: high[T] > high[T-N..T-1] AND high[T] > high[T+1..T+N]
-- A swing low at time T means: low[T]  < low[T-N..T-1]  AND low[T]  < low[T+1..T+N]
CREATE TABLE analytics.swing_points (
    id               UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    instrument_id    UUID        NOT NULL REFERENCES market.instruments(id),
    timeframe        VARCHAR(5)  NOT NULL,
    candle_time      TIMESTAMPTZ NOT NULL,
    swing_type       VARCHAR(5)  NOT NULL,   -- HIGH, LOW
    price            NUMERIC(20,8) NOT NULL,
    lookback         INTEGER     NOT NULL,   -- N candles each side used for detection
    confirmed        BOOLEAN     NOT NULL DEFAULT FALSE,  -- true once right-side bars are complete
    computed_at      TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_swing_point
        UNIQUE (instrument_id, timeframe, candle_time, swing_type, lookback),
    CONSTRAINT chk_swing_type
        CHECK (swing_type IN ('HIGH','LOW'))
);

CREATE INDEX idx_swing_points_lookup
    ON analytics.swing_points(instrument_id, timeframe, swing_type, candle_time DESC);

-- ── analytics.support_resistance_levels ───────────────────────────────────────
-- Clusters of swing points that form support and resistance zones.
-- A level is active while price has not clearly broken through it.
CREATE TABLE analytics.support_resistance_levels (
    id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    instrument_id    UUID         NOT NULL REFERENCES market.instruments(id),
    timeframe        VARCHAR(5)   NOT NULL,
    level_type       VARCHAR(10)  NOT NULL,  -- SUPPORT, RESISTANCE
    price_zone_low   NUMERIC(20,8) NOT NULL,
    price_zone_high  NUMERIC(20,8) NOT NULL,
    touch_count      INTEGER      NOT NULL DEFAULT 1,
    first_seen_at    TIMESTAMPTZ  NOT NULL,
    last_seen_at     TIMESTAMPTZ  NOT NULL,
    active           BOOLEAN      NOT NULL DEFAULT TRUE,
    computed_at      TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_sr_type
        CHECK (level_type IN ('SUPPORT','RESISTANCE')),
    CONSTRAINT chk_sr_zone
        CHECK (price_zone_high >= price_zone_low)
);

CREATE INDEX idx_sr_levels_lookup
    ON analytics.support_resistance_levels(instrument_id, timeframe, level_type, active);

-- ── Trigger helper function reference ─────────────────────────────────────────
-- Note: accounts.set_updated_at() already exists from V4; analytics tables use
-- computed_at (immutable) rather than updated_at so no additional triggers needed.
