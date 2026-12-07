# Live market-data path (status 2026-12-07)

## Current path (verified live 2026-12-07)

```
MT5 terminal ──(MetaTrader5 Python API, polled per request)──▶ Python FastAPI :8000
   GET /ticks/{symbol}, /candles/{symbol}, /instruments/{symbol}   (read-only, unauthenticated)
        ▲
        │  Vite dev-server proxy  /py/* → :8000   (dev only; no auth, no validation)
        │
React Market Terminal: polls /py/ticks/{symbol} every 1 s (selected symbol only),
                        /py/candles/{symbol}?limit=3 every 5 s (forming bar), validates every tick.
```

Java is **not** in the live path. Java only serves stored candles and analysis (`/api/v1/market/candles`,
`/api/v1/analysis/*`) and reports Python/MT5 reachability (`/api/v1/market/status`).

### Gaps against the intended architecture (MT5 → Python → Java → React)

| Concern | Current | Required |
|---|---|---|
| Authentication | Live prices bypass JWT (proxy to an unauthenticated service) | Every client read goes through Java auth |
| Production | Works only with the Vite dev proxy; there is no production route to Python | Browser talks only to Java |
| Validation | Duplicated: frontend `parseTick`, nothing in Java | One authoritative validation in Java (the same data must feed risk and execution) |
| Time handling | Raw broker wall clock reaches the browser, labelled "server time" | Java converts with `BrokerTimeConverter` and sends both raw and UTC |
| Fan-out | Each browser tab polls Python separately | One Python poll per symbol regardless of client count |
| Risk/execution input | Not available to Java | Java must hold the latest validated quote per symbol for the risk gateway |

## Recommended smallest safe gateway (not implemented)

1. **Java `MarketQuoteService`** (single bean, no new persistence):
   - `getQuote(brokerSymbol)` calls the existing Python `GET /ticks/{symbol}` through `MarketDataClient`,
     with a 250 ms per-symbol cache and single-flight (concurrent callers share one Python call).
   - Validates exactly like the frontend: timestamp ≥ 2000-01-01, bid/ask > 0, ask ≥ bid, monotonic per symbol;
     rejects and counts invalid ticks (never forwards them).
   - Uses Python's `digits` / `spread_points` (added in B6) for precision.
   - Adds `receivedAt` (Java UTC clock) and, once Phase 0 is signed off, `utc` via `BrokerTimeConverter`
     while always keeping `serverTime` raw.
2. **Java `GET /api/v1/market/quotes/{symbol}`** (JWT-protected, read-only), returning
   `{symbol, serverTime, utc|null, bid, ask, digits, spreadPoints, receivedAt, stale}`.
3. **Frontend**: swap the `TickStream` fetch function from `/py/ticks` to the Java endpoint
   (one line in `useTickStream`); polling, freshness and chart logic stay unchanged.
4. **Later, only if polling load matters**: Server-Sent Events `GET /api/v1/market/quotes/stream?symbol=`,
   fed by one scheduled Python poll per subscribed symbol. No WebSocket infrastructure is needed for
   one supervisor and a handful of symbols.

This adds one service and one controller, reuses `MarketDataClient`, and does not duplicate market-data
processing: Python stays the MT5 adapter, Java becomes the single validated source for UI, risk and execution.
