-- market.candles: OHLCV historical candle data
--
-- Partitioning is deferred until data volume justifies it.
-- A unique constraint on (broker_instrument_id, timeframe, open_time)
-- prevents duplicate ingestion.
CREATE TABLE market.candles (
    id                   UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    instrument_id        UUID         NOT NULL REFERENCES market.instruments(id),
    broker_instrument_id UUID         NOT NULL REFERENCES market.broker_instruments(id),
    timeframe            VARCHAR(5)   NOT NULL,  -- M1, M5, M15, M30, H1, H4, D1, W1, MN1
    open_time            TIMESTAMPTZ  NOT NULL,
    open_price           NUMERIC(20,8) NOT NULL,
    high_price           NUMERIC(20,8) NOT NULL,
    low_price            NUMERIC(20,8) NOT NULL,
    close_price          NUMERIC(20,8) NOT NULL,
    tick_volume          BIGINT       NOT NULL DEFAULT 0,
    real_volume          BIGINT,
    spread               INTEGER,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_candle_high_low
        CHECK (high_price >= low_price),
    CONSTRAINT chk_candle_high_open
        CHECK (high_price >= open_price),
    CONSTRAINT chk_candle_high_close
        CHECK (high_price >= close_price),
    CONSTRAINT chk_candle_low_open
        CHECK (low_price  <= open_price),
    CONSTRAINT chk_candle_low_close
        CHECK (low_price  <= close_price),
    CONSTRAINT chk_candle_prices_positive
        CHECK (open_price > 0 AND high_price > 0 AND low_price > 0 AND close_price > 0),
    CONSTRAINT uq_candle
        UNIQUE (broker_instrument_id, timeframe, open_time)
);

-- Efficient chronological queries by instrument + timeframe
CREATE INDEX idx_candles_instrument_tf_time
    ON market.candles(instrument_id, timeframe, open_time DESC);

-- Fast lookup by broker source
CREATE INDEX idx_candles_broker_instrument_tf_time
    ON market.candles(broker_instrument_id, timeframe, open_time DESC);

COMMENT ON TABLE market.candles IS
    'OHLCV historical candles. Duplicate prevention via unique constraint on broker_instrument_id + timeframe + open_time.';

-- market.market_data_sync: tracks last successful synchronisation per instrument+timeframe
CREATE TABLE market.market_data_sync (
    id                   UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    broker_instrument_id UUID         NOT NULL REFERENCES market.broker_instruments(id),
    timeframe            VARCHAR(5)   NOT NULL,
    last_synced_at       TIMESTAMPTZ  NOT NULL,
    last_candle_time     TIMESTAMPTZ,
    candles_synced       INTEGER      NOT NULL DEFAULT 0,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (broker_instrument_id, timeframe)
);

CREATE TRIGGER trg_market_data_sync_updated_at
    BEFORE UPDATE ON market.market_data_sync
    FOR EACH ROW EXECUTE FUNCTION accounts.set_updated_at();
