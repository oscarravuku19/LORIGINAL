I now have everything needed to produce a comprehensive answer. Let me compile it.

## LFT Market Data Architecture — Full Inventory for Phase 3 Analysis Engine
1. Market Package — All Files and Key Purposes
   Location: backend/src/main/java/com/loriginal/lft/market/

Entities (entity/)
File	Purpose
Instrument.java	Canonical instrument (broker-agnostic). Fields: id (UUID), symbol (VARCHAR 20, unique), displayName, baseCurrency, quoteCurrency, category (InstrumentCategory enum), active, createdAt, updatedAt. Table: market.instruments.
BrokerInstrument.java	Broker-specific symbol mapping. Links to Instrument via FK. Fields: id, instrument (ManyToOne), brokerName, brokerSymbol, pricePrecision (default 5), volumeMin/Max/Step (BigDecimal), contractSize, active, timestamps. Table: market.broker_instruments.
Candle.java	OHLCV historical candle. Fields: id, instrument (ManyToOne, LAZY), brokerInstrument (ManyToOne, LAZY), timeframe (String), openTime (Instant), openPrice/highPrice/lowPrice/closePrice (BigDecimal, NUMERIC 20,8), tickVolume (long), realVolume (Long, nullable), spread (Integer, nullable), createdAt. Table: market.candles. No updatedAt — candles are immutable.
BackfillJob.java	Tracks a historical backfill operation. Inner enum Status: PENDING, RUNNING, COMPLETED, FAILED, CANCELLED. Fields: id, brokerInstrument (ManyToOne), timeframe, requestedFrom/To, batchSize (default 1000), status, startedAt, completedAt, errorMessage, cursorTime (resume point), totalFetched, totalPersisted, batchesCompleted, timestamps. Table: market.backfill_jobs.
MarketDataSync.java	Last successful sync record per broker instrument + timeframe. Fields: id, brokerInstrument (ManyToOne), timeframe, lastSyncedAt, lastCandleTime, candlesSynced, timestamps. Table: market.market_data_sync. Unique on (broker_instrument_id, timeframe).
Timeframe.java	Enum of valid timeframes: M1, M5, M15, M30, H1, H4, D1, W1, MN1. Provides fromLabel(String) which throws IllegalArgumentException for unknown values.
InstrumentCategory.java	Enum: MAJOR, MINOR, EXOTIC, METAL, OTHER.
Repositories (repository/)
File	Key Methods
CandleRepository.java	findByInstrumentTimeframeAndRange(instrumentId, timeframe, from, to, Pageable) — JPQL with JOIN FETCH instrument, ordered ASC; findLatestByInstrumentAndTimeframe(instrumentId, timeframe, Pageable) — ordered DESC, newest-first; findLatestCandleTime(brokerInstrumentId, timeframe) — returns Optional<Instant> for resume logic; existsByBrokerInstrumentIdAndTimeframeAndOpenTime(...) — duplicate guard; countByInstrumentIdAndTimeframe(...)
InstrumentRepository.java	findBySymbol(String), findByActiveTrue(), findByCategoryAndActiveTrue(InstrumentCategory), existsBySymbol(String)
BrokerInstrumentRepository.java	findByBrokerNameAndBrokerSymbol(...), findByBrokerNameAndActiveTrue(String), findByInstrumentIdAndActiveTrue(UUID), existsByBrokerNameAndBrokerSymbol(...)
MarketDataSyncRepository.java	findByBrokerInstrumentIdAndTimeframe(UUID, String), findAllByOrderByLastSyncedAtDesc()
BackfillJobRepository.java	(not read in full, but used by BackfillService)
Services (service/)
File	Purpose
CandleService.java	Provides getCandles(symbol, timeframe, from, to, limit) for DB reads and ingestCandles(brokerName, brokerSymbol, timeframe, from, limit) for fetch-validate-persist pipeline. Default limit 500, max 5000.
InstrumentService.java	Finds instruments, broker mappings, syncs from broker via Python.
BackfillService.java	Orchestrates batch backfill jobs: createAndRun, listAll, getById, resume, cancel.
BackfillProgressService.java	Tracks/reports progress of running backfill jobs.
CandleValidationService.java	Validates OHLC relationships in raw candles from Python before persistence.
MarketDataClient.java	HTTP client that calls the Python FastAPI service at lft.market-data-service.url (default http://localhost:8000).
MarketStatusService.java	Returns MarketStatusResponse (MT5 connection status, etc.).
Controllers (controller/)
File	Endpoints
MarketController.java	GET /api/v1/market/status, GET /api/v1/market/instruments, GET /api/v1/market/instruments/{symbol}, GET /api/v1/market/instruments/{symbol}/mappings, POST /api/v1/market/instruments/sync, GET /api/v1/market/candles/{symbol}?timeframe=&from=&to=&limit=, POST /api/v1/market/candles/ingest
BackfillController.java	POST /api/v1/market/backfill, GET /api/v1/market/backfill, GET /api/v1/market/backfill/{id}, POST /api/v1/market/backfill/{id}/resume, POST /api/v1/market/backfill/{id}/cancel
DTOs (dto/)
File	Fields
CandleResponse.java	id, symbol, timeframe, openTime, open, high, low, close, tickVolume, realVolume, spread. Factory: CandleResponse.from(Candle c).
PythonCandleDto.java	openTime, open, high, low, close, tickVolume, realVolume, spread. Jackson @JsonProperty maps snake_case from Python.
InstrumentResponse.java	id, symbol, displayName, baseCurrency, quoteCurrency, category, active, createdAt
BrokerInstrumentResponse.java	(not read in full — maps broker instrument fields)
BackfillJobResponse.java	(maps BackfillJob fields including status, totalPersisted, etc.)
BackfillRequest.java	brokerName, brokerSymbol, timeframe, from, to, batchSize
IngestResult.java	fetched, valid, persisted, message
SyncRequest.java	brokerName
SyncResult.java	sync outcome
MarketStatusResponse.java	MT5 status fields
PythonInstrumentDto.java	Maps Python instrument payload
PythonMt5StatusDto.java	Maps MT5 status from Python
2. Schema Definitions — V5, V6, V7 Migrations
   V5 — market.instruments and market.broker_instruments
   sql

-- market.instruments
id               UUID         PRIMARY KEY DEFAULT gen_random_uuid()
symbol           VARCHAR(20)  NOT NULL UNIQUE
display_name     VARCHAR(100) NOT NULL
base_currency    VARCHAR(10)  NOT NULL
quote_currency   VARCHAR(10)  NOT NULL
category         VARCHAR(20)  NOT NULL  -- MAJOR, MINOR, EXOTIC, METAL, OTHER
active           BOOLEAN      NOT NULL DEFAULT TRUE
created_at       TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
updated_at       TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
-- Trigger: trg_instruments_updated_at

-- market.broker_instruments
id               UUID         PRIMARY KEY DEFAULT gen_random_uuid()
instrument_id    UUID         NOT NULL REFERENCES market.instruments(id) ON DELETE CASCADE
broker_name      VARCHAR(100) NOT NULL
broker_symbol    VARCHAR(50)  NOT NULL
price_precision  INTEGER      NOT NULL DEFAULT 5
volume_min       NUMERIC(20,8)
volume_max       NUMERIC(20,8)
volume_step      NUMERIC(20,8)
contract_size    NUMERIC(20,8)
active           BOOLEAN      NOT NULL DEFAULT TRUE
created_at/updated_at TIMESTAMPTZ
UNIQUE (broker_name, broker_symbol)
-- Indexes: broker_name+broker_symbol, instrument_id
Seeded with 42 canonical instruments: 7 major forex pairs, 21 minor, 10 exotic, plus XAUUSD and XAGUSD (metals).

V6 — market.candles and market.market_data_sync
sql

-- market.candles
id                   UUID         PRIMARY KEY DEFAULT gen_random_uuid()
instrument_id        UUID         NOT NULL REFERENCES market.instruments(id)
broker_instrument_id UUID         NOT NULL REFERENCES market.broker_instruments(id)
timeframe            VARCHAR(5)   NOT NULL   -- M1, M5, M15, M30, H1, H4, D1, W1, MN1
open_time            TIMESTAMPTZ  NOT NULL
open_price           NUMERIC(20,8) NOT NULL
high_price           NUMERIC(20,8) NOT NULL
low_price            NUMERIC(20,8) NOT NULL
close_price          NUMERIC(20,8) NOT NULL
tick_volume          BIGINT       NOT NULL DEFAULT 0
real_volume          BIGINT       -- nullable, broker-dependent
spread               INTEGER      -- nullable, broker-dependent
created_at           TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP

-- Check constraints:
chk_candle_high_low:    high_price >= low_price
chk_candle_high_open:   high_price >= open_price
chk_candle_high_close:  high_price >= close_price
chk_candle_low_open:    low_price  <= open_price
chk_candle_low_close:   low_price  <= close_price
chk_candle_prices_positive: all prices > 0

-- Unique constraint (deduplication key):
uq_candle: (broker_instrument_id, timeframe, open_time)

-- Indexes:
idx_candles_instrument_tf_time:        (instrument_id, timeframe, open_time DESC)
idx_candles_broker_instrument_tf_time: (broker_instrument_id, timeframe, open_time DESC)

-- market.market_data_sync
id/broker_instrument_id/timeframe/last_synced_at/last_candle_time/candles_synced/timestamps
UNIQUE (broker_instrument_id, timeframe)
V7 — market.backfill_jobs
sql

id                   UUID PRIMARY KEY DEFAULT gen_random_uuid()
broker_instrument_id UUID NOT NULL REFERENCES market.broker_instruments(id)
timeframe            VARCHAR(5) NOT NULL
requested_from       TIMESTAMPTZ NOT NULL
requested_to         TIMESTAMPTZ NOT NULL
batch_size           INTEGER NOT NULL DEFAULT 1000
status               VARCHAR(20) NOT NULL DEFAULT 'PENDING'
-- CHECK: IN ('PENDING','RUNNING','COMPLETED','FAILED','CANCELLED')
started_at           TIMESTAMPTZ
completed_at         TIMESTAMPTZ
error_message        TEXT
cursor_time          TIMESTAMPTZ    -- resume point for interrupted jobs
total_fetched        INTEGER NOT NULL DEFAULT 0
total_persisted      INTEGER NOT NULL DEFAULT 0
batches_completed    INTEGER NOT NULL DEFAULT 0
created_at/updated_at TIMESTAMPTZ
CONSTRAINT chk_backfill_dates: requested_to > requested_from
-- Indexes: (broker_instrument_id, timeframe), (status)
-- Trigger: trg_backfill_jobs_updated_at
3. Analytics Schema
   There are zero analytics schema migration files. The Flyway config in application.properties declares the analytics schema in its list (spring.flyway.schemas=accounts,market,strategies,trading,risk,analytics,ai,audit) with spring.flyway.create-schemas=false, meaning the schema is expected to exist but no tables have been created yet. The backend/src/main/java/com/loriginal/lft/analytics/service/ directory exists but is completely empty. No analytics Java code, no analytics SQL migrations.

4. Python Services Structure
   Root: python-services/

run.py — entry point
requirements.txt
app/ — FastAPI application
app/

main.py — creates the FastAPI app, registers 4 routers: health, instruments, candles, ticks. CORS restricted to localhost:8080 only. GET-only methods allowed.
__init__.py
api/
dependencies.py — DI providers (get_candle_service, get_connection_manager)
routes/
health.py — GET /health (basic health check), GET /health/mt5 (MT5 connection status)
instruments.py — GET /instruments (all symbols), GET /instruments/{symbol} (single symbol metadata)
candles.py — GET /candles/{symbol}?timeframe=&from=&to=&limit= → returns list[CandleData]
ticks.py — GET /ticks/{symbol} (latest bid/ask tick)
config/ — settings, logging config
models/
candle.py — CandleData (Pydantic: open_time, open, high, low, close, tick_volume, real_volume, spread; validators for positive prices and OHLC relationships) + TickData (time, bid, ask, last, spread_points)
instrument.py — InstrumentInfo (symbol, description, currency_base, currency_profit, digits, volume_min/max/step, trade_contract_size)
services/
candle_service.py — CandleService.get_candles(symbol, timeframe, from_dt, to_dt, limit): uses copy_rates_range (both dates), copy_rates_from (from only), or copy_rates_from_pos (neither). Also get_latest_tick(symbol). Returns [] on MT5 unavailability — never fabricates.
instrument_service.py — InstrumentService.get_all_symbols() and get_symbol(symbol) — queries MT5 terminal.
mt5/ — MT5 connection manager and timeframe constant mappings
5. application.properties — Analytics/Analysis Config
   properties

# PostgreSQL
spring.datasource.url=jdbc:postgresql://localhost:5432/lft_db
spring.datasource.username=lft_app

# Flyway — schemas managed:
spring.flyway.schemas=accounts,market,strategies,trading,risk,analytics,ai,audit
spring.flyway.create-schemas=false

# Market data Python service
lft.market-data-service.url=${LFT_MARKET_DATA_SERVICE_URL:http://localhost:8000}
lft.market-data-service.connect-timeout-ms=3000
lft.market-data-service.read-timeout-ms=30000

# Backfill
lft.backfill.batch-pause-ms=500
There is no analytics-specific config key. The analytics schema is listed in Flyway's managed schemas but no config keys reference it. No lft.analytics.* or similar properties exist.

6. CandleRepository — What Data Can Be Retrieved
   The repository provides four retrieval paths:

Range query (findByInstrumentTimeframeAndRange): given a canonical instrumentId (UUID), timeframe (String), from (Instant), to (Instant), and a Pageable for limit — returns List<Candle> ordered open_time ASC. JOIN FETCHes instrument to avoid lazy load exceptions. This is the primary path for analysis windows.

Latest N candles (findLatestByInstrumentAndTimeframe): given instrumentId, timeframe, and Pageable — returns newest-first. CandleService.getCandles() calls .reversed() on the result to restore chronological order before mapping to DTOs.

Latest candle time for a broker instrument (findLatestCandleTime): returns Optional<Instant> — the MAX(open_time) for a (brokerInstrumentId, timeframe) pair. Used by ingest to determine resume point.

Duplicate check (existsByBrokerInstrumentIdAndTimeframeAndOpenTime): boolean existence check for the unique key — used before each insert to avoid constraint violations.

Count (countByInstrumentIdAndTimeframe): total candle count for a canonical instrument + timeframe.

Important for analytics: Queries 1 and 2 operate on instrument_id (canonical), not broker_instrument_id. This means analysis can aggregate across brokers — candles from multiple broker mappings of EURUSD all share the same instrument_id. The CandleService.getCandles() call uses instrument.getSymbol() lookup, enforces limit <= 5000, and validates the timeframe enum before hitting the DB.

7. CandleResponse DTO
   java

public record CandleResponse(
UUID id,
String symbol,       // from c.getInstrument().getSymbol() — canonical symbol
String timeframe,
Instant openTime,
BigDecimal open,
BigDecimal high,
BigDecimal low,
BigDecimal close,
long tickVolume,
Long realVolume,     // nullable
Integer spread       // nullable
) {}
Factory method CandleResponse.from(Candle c) populates all fields. The symbol field resolves the canonical instrument symbol (e.g. "EURUSD"), not the broker symbol. realVolume and spread are nullable — broker-dependent.

8. Existing Analysis/Analytics Code
   None exists anywhere in the codebase.

backend/.../analytics/service/ — directory exists, contains zero files.
No analytics SQL migrations — the analytics schema has no tables.
No analytics-related properties in application.properties.
The Python services/ directory contains only candle_service.py and instrument_service.py — no analysis, indicator, or strategy code.
The strategies/ and tests/ directories at the project root were not explored in depth, but nothing in the backend or Python service touches analytics computation.
What You Can Reuse
For Phase 3 analysis engine, the following are directly reusable without modification:

CandleRepository.findByInstrumentTimeframeAndRange — feeds any analysis window; supports Pageable for large dataset chunking.
InstrumentRepository.findByActiveTrue() and findByCategoryAndActiveTrue() — instrument enumeration for batch analysis.
CandleResponse record — clean flat representation ready to serialize to Python or for in-process computation.
Timeframe enum — validated timeframe constants; Timeframe.fromLabel() is the validation entry point.
market.candles indexes — (instrument_id, timeframe, open_time DESC) already covers range scans by instrument+timeframe; analysis queries will hit this index.
Python CandleService.get_candles() — if the analysis engine needs fresh data from MT5 directly (bypassing the DB), this service already handles range, forward-from, and latest-N fetch modes, with proper validation.
market.instruments seed data — 42 instruments pre-loaded across MAJOR/MINOR/EXOTIC/METAL categories, ready to use as analysis targets. Complete market package entity inventory (Instrument, BrokerInstrument, Candle, BackfillJob, MarketDataSync, Timeframe, InstrumentCategory) All repository interfaces with every declared query method All service classes and their key methods (CandleService full implementation read) Both controllers (MarketController, BackfillController) with all endpoints All DTOs (CandleResponse, PythonCandleDto, InstrumentResponse, BackfillJobResponse, BackfillRequest, IngestResult, SyncRequest, PythonCandleDto, PythonMt5StatusDto) V5, V6, V7 migration SQL — exact columns, types, constraints, indexes, triggers application.properties — full contents including all schema and market data config Python services full structure: main.py, all 4 route files, candle_service.py, instrument_service.py, candle.py model, instrument.py model Analytics schema status — confirmed zero tables, zero migrations, empty service directory BackfillJobRepository.java full contents (only name confirmed from directory listing) BrokerInstrumentResponse.java, BackfillJobResponse.java, IngestResult.java, SyncResult.java full contents (names confirmed, contents not read) Python mt5/ directory contents (connection manager and timeframe mapping details) Python config/settings.py (candle_max_limit, candle_default_limit values) strategies/ and tests/ root directories (not explored) backend/src/main/java/com/loriginal/lft/market/repository/CandleRepository.java backend/src/main/resources/db/migration/V6__create_market_candles.sql backend/src/main/resources/db/migration/V5__create_market_instruments.sql backend/src/main/java/com/loriginal/lft/market/entity/Candle.java python-services/app/services/candle_service.py backend/src/main/java/com/loriginal/lft/market/service/CandleService.java backend/src/main/resources/application.properties backend/src/main/resources/db/migration/V7__create_backfill_jobs.sql backend/src/main/java/com/loriginal/lft/market/repository/CandleRepository.java Primary data access interface for the analysis engine — defines all JPQL queries for candle retrieval by instrument, timeframe, and time range backend/src/main/resources/db/migration/V6__create_market_candles.sql Exact schema for market.candles — all columns, types, check constraints, unique key, and indexes that the analysis engine will query against backend/src/main/java/com/loriginal/lft/market/service/CandleService.java Service layer for candle retrieval and ingestion — shows the full pipeline from symbol lookup through pagination to CandleResponse mapping backend/src/main/resources/db/migration/V5__create_market_instruments.sql Schema for market.instruments and market.broker_instruments, including the 42 seeded canonical instruments available for analysis python-services/app/services/candle_service.py Python-side candle fetch logic — the three MT5 retrieval modes (range, forward-from, latest-N) and the data model the analysis engine can call or mirror
I have everything I need. No existing analytics code — clean slate in the analytics schema.

Implementation plan
What to reuse: CandleRepository.findByInstrumentTimeframeAndRange, InstrumentRepository, Timeframe enum, CandleResponse, existing market.candles indexes.

New files:

Layer	Files
DB migration	V8__create_analytics_tables.sql
Python
analysis_service.py
,
analysis.py
,
analysis.py
, tests
Java entity
IndicatorResult.java
, SwingPoint.java, SupportResistanceLevel.java
Java repo
IndicatorResultRepository.java
, etc.
Java service
AnalysisService.java
, AnalyticsClient.java
Java DTO
AnalysisRequest.java
, AnalysisResponse.java, etc.
Java controller
AnalysisController.java
Architecture: Java calls Python via HTTP (like the candle pipeline) with OHLCV arrays. Python does the maths, returns structured results. Java persists and exposes via REST. Python can also be called directly for ad-hoc calculations without persistence. Calculations are deterministic — same input always produces same output.

