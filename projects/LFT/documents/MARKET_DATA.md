# LFT Market Data

## 1. Overview

The market data foundation consists of two components:

1. **Python market-data service** — connects to the MetaTrader 5 terminal, retrieves instrument metadata and historical OHLCV candles, and exposes them through a FastAPI HTTP service.
2. **Java backend integration** — queries the Python service, validates candle data, persists it to PostgreSQL, and exposes it through authenticated REST endpoints.

This phase is **READ-ONLY**. No order placement, position modification or execution is implemented.

---

## 2. Architecture

```text
Java backend (port 8080)
        |
   MarketDataClient (RestClient)
        |
Python service (port 8000)
        |
   Mt5ConnectionManager
        |
MetaTrader 5 terminal
        |
   Broker server (READ-ONLY)
```

The Python service does **not** connect to PostgreSQL. Java owns all persistence.

---

## 3. Database tables

All tables are in the `market` schema.

### market.instruments
Canonical instrument definitions, independent of any broker.

| Column | Type | Notes |
|---|---|---|
| `id` | UUID | Primary key |
| `symbol` | VARCHAR(20) | Unique canonical symbol (e.g. EURUSD) |
| `display_name` | VARCHAR(100) | Human-readable name |
| `base_currency` | VARCHAR(10) | Base currency |
| `quote_currency` | VARCHAR(10) | Quote currency |
| `category` | VARCHAR(20) | MAJOR, MINOR, EXOTIC, METAL, OTHER |
| `active` | BOOLEAN | Active flag |
| `created_at` | TIMESTAMPTZ | Immutable |
| `updated_at` | TIMESTAMPTZ | DB trigger maintained |

Seeded with 42 instruments across majors, minors, exotics and metals.

### market.broker_instruments
Broker-specific symbol mappings and trading metadata.

| Column | Type | Notes |
|---|---|---|
| `id` | UUID | Primary key |
| `instrument_id` | UUID | FK → instruments |
| `broker_name` | VARCHAR(100) | Broker identifier |
| `broker_symbol` | VARCHAR(50) | Broker's symbol name |
| `price_precision` | INTEGER | Decimal digits |
| `volume_min/max/step` | NUMERIC(20,8) | Trading volume constraints |
| `contract_size` | NUMERIC(20,8) | Contract size |
| `active` | BOOLEAN | Active flag |

Unique constraint on `(broker_name, broker_symbol)`.

### market.candles
OHLCV historical candle data.

| Column | Type | Notes |
|---|---|---|
| `id` | UUID | Primary key |
| `instrument_id` | UUID | FK → instruments |
| `broker_instrument_id` | UUID | FK → broker_instruments |
| `timeframe` | VARCHAR(5) | M1, M5, M15, M30, H1, H4, D1, W1, MN1 |
| `open_time` | TIMESTAMPTZ | UTC candle open time |
| `open/high/low/close_price` | NUMERIC(20,8) | OHLC prices |
| `tick_volume` | BIGINT | Tick volume |
| `real_volume` | BIGINT | Real volume (nullable) |
| `spread` | INTEGER | Spread in points (nullable) |

Unique constraint on `(broker_instrument_id, timeframe, open_time)` — duplicates rejected at DB level.
OHLC relationships enforced by CHECK constraints.

### market.market_data_sync
Tracks last successful sync per broker instrument + timeframe.

---

## 4. Supported timeframes

| Label | Description |
|---|---|
| M1 | 1 minute |
| M5 | 5 minutes |
| M15 | 15 minutes |
| M30 | 30 minutes |
| H1 | 1 hour |
| H4 | 4 hours |
| D1 | Daily |
| W1 | Weekly |
| MN1 | Monthly |

---

## 5. Java API endpoints

All endpoints require JWT authentication.

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/api/v1/market/status` | Python service + MT5 connection status |
| `GET` | `/api/v1/market/instruments` | List all active canonical instruments |
| `GET` | `/api/v1/market/instruments/{symbol}` | Get one instrument |
| `GET` | `/api/v1/market/instruments/{symbol}/mappings` | Broker mappings for a symbol |
| `POST` | `/api/v1/market/instruments/sync` | Sync broker instruments from Python service |
| `GET` | `/api/v1/market/candles/{symbol}` | Query stored candles |
| `POST` | `/api/v1/market/candles/ingest` | Trigger candle ingestion from Python service |

### Candle query parameters

```
GET /api/v1/market/candles/EURUSD?timeframe=H1&limit=500
GET /api/v1/market/candles/EURUSD?timeframe=H1&from=2026-01-01T00:00:00Z&to=2026-12-01T00:00:00Z
```

---

## 6. Python service endpoints

The Python service runs on `http://localhost:8000` by default and is **not** publicly accessible.

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/health` | Service health |
| `GET` | `/mt5/status` | MT5 connection status |
| `GET` | `/instruments` | All broker symbols from MT5 |
| `GET` | `/instruments/{symbol}` | Single symbol metadata |
| `GET` | `/candles/{symbol}?timeframe=H1&limit=500` | Historical candles |
| `GET` | `/ticks/{symbol}` | Latest bid/ask tick |

---

## 7. Environment variables

| Variable | Required | Default | Purpose |
|---|---|---|---|
| `LFT_DB_PASSWORD` | Yes | — | PostgreSQL password |
| `LFT_JWT_SECRET` | Yes | — | JWT signing key |
| `LFT_MARKET_DATA_SERVICE_URL` | No | `http://localhost:8000` | Python service URL |
| `LFT_MDS_HOST` | No | `127.0.0.1` | Python service bind host |
| `LFT_MDS_PORT` | No | `8000` | Python service bind port |
| `MT5_LOGIN` | No | — | MT5 account login (uses open terminal if unset) |
| `MT5_PASSWORD` | No | — | MT5 account password (never logged) |
| `MT5_SERVER` | No | — | MT5 broker server address |

---

## 8. MT5 terminal requirements

- MetaTrader 5 terminal must be installed on the **same machine** as the Python service (Windows only — MT5 Python API is Windows-only).
- The terminal must be running and logged in to a broker account before the Python service starts.
- If `MT5_LOGIN`, `MT5_PASSWORD`, and `MT5_SERVER` are set, the service attempts to connect programmatically. Otherwise it uses the already-open terminal session.
- If MT5 is unavailable, the Java backend continues to function using data already stored in PostgreSQL.

---

## 9. Starting the services

### Java backend

```powershell
# From backend/
.\mvnw.cmd spring-boot:run
```

### Python market-data service

```powershell
# From python-services/
# 1. Install dependencies (first time only)
.\.venv\Scripts\python.exe -m pip install -r requirements.txt

# 2. Copy and configure environment
Copy-Item .env.example .env
# Edit .env as needed

# 3. Start the service
.\.venv\Scripts\python.exe run.py
```

The service will be available at `http://localhost:8000`. Documentation at `http://localhost:8000/docs`.

---

## 10. Retrieving historical candles (workflow)

1. Start both services.
2. Register/login to get a JWT access token.
3. Sync broker instruments:
   ```powershell
   Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/v1/market/instruments/sync `
     -Headers @{Authorization="Bearer $token"} `
     -ContentType "application/json" `
     -Body '{"brokerName":"MyBroker"}'
   ```
4. Ingest candles:
   ```powershell
   Invoke-RestMethod -Method Post `
     "http://localhost:8080/api/v1/market/candles/ingest?brokerName=MyBroker&brokerSymbol=EURUSD&timeframe=H1&limit=1000" `
     -Headers @{Authorization="Bearer $token"}
   ```
5. Query stored candles:
   ```powershell
   Invoke-RestMethod `
     "http://localhost:8080/api/v1/market/candles/EURUSD?timeframe=H1&limit=200" `
     -Headers @{Authorization="Bearer $token"}
   ```

---

## 11. Known limitations

- MT5 Python API is Windows-only. The service will start on other platforms but MT5 features will be unavailable.
- Candle ingestion is triggered manually or via the API. No automated scheduler is implemented yet.
- No WebSocket streaming for live price updates.
- The sync endpoint uses a heuristic to match broker symbols to canonical instruments; unrecognised symbols are skipped and logged.
- Access tokens are stateless — the Python service does not validate JWT tokens directly. It is protected by running only on localhost.
