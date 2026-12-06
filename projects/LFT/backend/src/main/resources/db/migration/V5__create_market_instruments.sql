-- market.instruments: canonical instrument definitions
CREATE TABLE market.instruments (
    id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    symbol           VARCHAR(20)  NOT NULL UNIQUE,
    display_name     VARCHAR(100) NOT NULL,
    base_currency    VARCHAR(10)  NOT NULL,
    quote_currency   VARCHAR(10)  NOT NULL,
    category         VARCHAR(20)  NOT NULL,  -- MAJOR, MINOR, EXOTIC, METAL, OTHER
    active           BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TRIGGER trg_instruments_updated_at
    BEFORE UPDATE ON market.instruments
    FOR EACH ROW EXECUTE FUNCTION accounts.set_updated_at();

-- market.broker_instruments: broker-specific symbol mappings and trading metadata
CREATE TABLE market.broker_instruments (
    id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    instrument_id    UUID         NOT NULL REFERENCES market.instruments(id) ON DELETE CASCADE,
    broker_name      VARCHAR(100) NOT NULL,
    broker_symbol    VARCHAR(50)  NOT NULL,
    price_precision  INTEGER      NOT NULL DEFAULT 5,
    volume_min       NUMERIC(20,8),
    volume_max       NUMERIC(20,8),
    volume_step      NUMERIC(20,8),
    contract_size    NUMERIC(20,8),
    active           BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (broker_name, broker_symbol)
);

CREATE TRIGGER trg_broker_instruments_updated_at
    BEFORE UPDATE ON market.broker_instruments
    FOR EACH ROW EXECUTE FUNCTION accounts.set_updated_at();

CREATE INDEX idx_broker_instruments_instrument_id
    ON market.broker_instruments(instrument_id);

CREATE INDEX idx_broker_instruments_broker_symbol
    ON market.broker_instruments(broker_name, broker_symbol);

-- Seed canonical instruments
INSERT INTO market.instruments (symbol, display_name, base_currency, quote_currency, category) VALUES
  -- Major forex pairs
  ('EURUSD', 'Euro / US Dollar',          'EUR', 'USD', 'MAJOR'),
  ('GBPUSD', 'British Pound / US Dollar', 'GBP', 'USD', 'MAJOR'),
  ('USDJPY', 'US Dollar / Japanese Yen',  'USD', 'JPY', 'MAJOR'),
  ('USDCHF', 'US Dollar / Swiss Franc',   'USD', 'CHF', 'MAJOR'),
  ('AUDUSD', 'Australian Dollar / US Dollar', 'AUD', 'USD', 'MAJOR'),
  ('USDCAD', 'US Dollar / Canadian Dollar',   'USD', 'CAD', 'MAJOR'),
  ('NZDUSD', 'New Zealand Dollar / US Dollar','NZD', 'USD', 'MAJOR'),
  -- Minor forex pairs
  ('EURGBP', 'Euro / British Pound',          'EUR', 'GBP', 'MINOR'),
  ('EURJPY', 'Euro / Japanese Yen',           'EUR', 'JPY', 'MINOR'),
  ('GBPJPY', 'British Pound / Japanese Yen',  'GBP', 'JPY', 'MINOR'),
  ('EURCAD', 'Euro / Canadian Dollar',        'EUR', 'CAD', 'MINOR'),
  ('EURCHF', 'Euro / Swiss Franc',            'EUR', 'CHF', 'MINOR'),
  ('EURAUD', 'Euro / Australian Dollar',      'EUR', 'AUD', 'MINOR'),
  ('EURNZD', 'Euro / New Zealand Dollar',     'EUR', 'NZD', 'MINOR'),
  ('GBPCAD', 'British Pound / Canadian Dollar','GBP', 'CAD', 'MINOR'),
  ('GBPCHF', 'British Pound / Swiss Franc',   'GBP', 'CHF', 'MINOR'),
  ('GBPAUD', 'British Pound / Australian Dollar','GBP','AUD','MINOR'),
  ('GBPNZD', 'British Pound / New Zealand Dollar','GBP','NZD','MINOR'),
  ('AUDJPY', 'Australian Dollar / Japanese Yen', 'AUD','JPY','MINOR'),
  ('CADJPY', 'Canadian Dollar / Japanese Yen',   'CAD','JPY','MINOR'),
  ('CHFJPY', 'Swiss Franc / Japanese Yen',       'CHF','JPY','MINOR'),
  ('NZDJPY', 'New Zealand Dollar / Japanese Yen','NZD','JPY','MINOR'),
  ('AUDCAD', 'Australian Dollar / Canadian Dollar','AUD','CAD','MINOR'),
  ('AUDCHF', 'Australian Dollar / Swiss Franc',   'AUD','CHF','MINOR'),
  ('AUDNZD', 'Australian Dollar / New Zealand Dollar','AUD','NZD','MINOR'),
  ('CADCHF', 'Canadian Dollar / Swiss Franc',     'CAD','CHF','MINOR'),
  ('NZDCAD', 'New Zealand Dollar / Canadian Dollar','NZD','CAD','MINOR'),
  ('NZDCHF', 'New Zealand Dollar / Swiss Franc',  'NZD','CHF','MINOR'),
  -- Exotic forex pairs
  ('USDZAR', 'US Dollar / South African Rand', 'USD', 'ZAR', 'EXOTIC'),
  ('USDMXN', 'US Dollar / Mexican Peso',       'USD', 'MXN', 'EXOTIC'),
  ('USDSGD', 'US Dollar / Singapore Dollar',   'USD', 'SGD', 'EXOTIC'),
  ('USDHKD', 'US Dollar / Hong Kong Dollar',   'USD', 'HKD', 'EXOTIC'),
  ('USDNOK', 'US Dollar / Norwegian Krone',    'USD', 'NOK', 'EXOTIC'),
  ('USDSEK', 'US Dollar / Swedish Krona',      'USD', 'SEK', 'EXOTIC'),
  ('USDDKK', 'US Dollar / Danish Krone',       'USD', 'DKK', 'EXOTIC'),
  ('USDPLN', 'US Dollar / Polish Zloty',       'USD', 'PLN', 'EXOTIC'),
  ('USDTRY', 'US Dollar / Turkish Lira',       'USD', 'TRY', 'EXOTIC'),
  ('USDHUF', 'US Dollar / Hungarian Forint',   'USD', 'HUF', 'EXOTIC'),
  ('USDCZK', 'US Dollar / Czech Koruna',       'USD', 'CZK', 'EXOTIC'),
  -- Metals
  ('XAUUSD', 'Gold / US Dollar',               'XAU', 'USD', 'METAL'),
  ('XAGUSD', 'Silver / US Dollar',             'XAG', 'USD', 'METAL');
