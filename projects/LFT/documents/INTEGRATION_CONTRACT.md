# LFT Integration Contract (parallel programme, demo trading)

Owner: integration owner (main agent). Workers implement against this document and MUST NOT edit files owned by
another workstream. Ask the integration owner (in your final report) for any change to a shared file.

Flow: `MT5 → Python market data → Java market/strategy → Risk Gateway → Candidate Lifecycle → Demo Execution → MT5`.
The React frontend only monitors and calls Java endpoints (and the existing read-only Python GETs).

## 1. Non-negotiable safety rules

1. Execution is DISABLED by default everywhere (Java `lft.execution.enabled=false`, Python `LFT_EXECUTION_ENABLED` unset).
   No test, script or verification may place an order (demo or live). MT5 calls in tests are mocked.
2. Nothing may bypass the Risk Gateway. Execution only accepts a persisted RISK_APPROVED decision.
3. Production `lft_db` is never written, migrated or started against. Only `lft_test` (explicit JDBC URL) is used.
   New migrations live in `backend/src/main/resources/db/migration-test/` (NOT in `db/migration`), and are only
   applied when `spring.flyway.locations` explicitly includes `classpath:db/migration-test` (lft_test runs).
4. Do not weaken data-quality checks. Do not claim profitability. Never present synthetic data as real results.
5. Do not modify V1–V9, S2 (Python candle files), S4 (Java market ingestion files) or Strategy Engine V1 files
   except where this document assigns it.
6. Never print or store secrets (`LFT_DB_PASSWORD`, `LFT_JWT_SECRET`, execution token).

## 2. Workstream ownership

| WS | Owner | Owns (create/edit) | Must not touch |
|----|-------|--------------------|----------------|
| Python broker+execution | worker P | `python-services/app/api/routes/{account,execution}.py`, `app/services/{account_service,execution_service}.py`, `app/models/{account,execution}.py`, `app/main.py` (router registration only), `python-services/tests/test_{account,execution}_*.py` | `candle_service.py`, `candles.py`, `server_time.py`, `analysis_*` |
| Java risk + broker client | worker R | `backend/.../lft/risk/**` except `risk/api/**`, `backend/.../lft/broker/**` except the 5 shared files below, tests under `.../risk/**`, `.../broker/**` | `risk/api/**` (shared, read-only) |
| Java backtest | worker B | `backend/.../lft/backtest/**` + tests | strategies/**, risk/** |
| Data reliability | worker D | `backend/.../lft/market/health/**`, `backend/.../lft/market/tick/**` + tests, `documents/DATA_RELIABILITY.md`, `documents/S5_PLAN.md`, read-only scripts in `%TEMP%` | all existing `market/**` files (S4), DB writes except lft_test dry runs in rolled-back transactions |
| Frontend | worker F | `frontend/**` | backend, python |
| Lifecycle, scanner, execution (Java), kill switch, system monitor, migrations, config, integration | integration owner | `strategies/lifecycle/**`, `strategies/scheduler/**`, `execution/**`, `system/monitor/**`, `config/**`, `db/migration-test/**`, `application.properties`, this document | — |

Shared, read-only for workers (created by the integration owner):
`broker/{BrokerAccount,SymbolSpec,BrokerPosition,BrokerDeal,BrokerStateProvider}.java`,
`risk/api/{TradeIntent,RiskContext,RiskDecision,RiskEngine,RiskGateway,KillSwitch}.java`,
`strategies/engine/**` (Strategy Engine V1).

Configuration: do NOT edit `application.properties`. Put defaults in `@DefaultValue` / `@Value("${...:default}")`.

## 3. Building and testing in parallel

Only one Maven build may run at a time. Always use the serialized runner:

```
powershell -NoProfile -ExecutionPolicy Bypass -File "$env:TEMP\lft_mvn.ps1" -Tests "MyTest,My*Test" -Tag <yourtag>
# result: $env:TEMP\lft_mvn_<tag>_done.txt (exit=N), log: $env:TEMP\lft_mvn_<tag>.txt
```

Run it via a background process (it can wait for the mutex) and poll the done file. Run only your own tests.
If compilation fails in a file you do not own, wait and retry; never edit it. Write each Java file completely
in one step so the tree keeps compiling. Python: `.venv\Scripts\python.exe -m pytest -q tests/...` from
`python-services`. Frontend: `npm run typecheck` and `npm test` from `frontend`.
Do not start/stop the Python service on :8000 (it runs the S2 code); do not start the Java backend (the
integration owner does that against lft_test).

Known pre-existing failures (ignore, report separately): `AuthControllerTest` (10 errors), `SystemUserServiceTest` (1).

## 4. Python contract (worker P)

All times are RAW broker server wall clock (`*_raw` seconds, `*_msc` milliseconds), exactly as S2. Decimals as strings.
Read-only endpoints (no auth, same as existing GETs):

- `GET /account` → `{login, server, company, currency, balance, equity, margin, margin_free, margin_level, leverage, trade_mode: DEMO|CONTEST|REAL, trade_allowed, trade_expert}`; 503 if MT5 unavailable.
- `GET /symbols/{symbol}/spec` → `{symbol, digits, point, trade_tick_size, trade_tick_value, trade_tick_value_profit, trade_tick_value_loss, trade_contract_size, volume_min, volume_max, volume_step, currency_base, currency_profit, currency_margin, stops_level, freeze_level, spread_points, trade_mode: DISABLED|LONGONLY|SHORTONLY|CLOSEONLY|FULL, filling_mode, bid, ask, tick_time_msc}`; 404 unknown symbol; null for any value MT5 did not provide.
- `GET /positions` → `[{ticket, identifier, symbol, type: BUY|SELL, volume, price_open, sl, tp, price_current, profit, swap, time_raw, time_msc, magic, comment}]`
- `GET /history/deals?server_from=<int>&server_to=<int>` (half-open raw window) → `[{ticket, order, position_id, symbol, type, entry: IN|OUT|INOUT|OUT_BY, volume, price, profit, commission, swap, fee, time_raw, time_msc, magic, comment}]`

Execution endpoints (restricted):

- Guards, ALL required for any POST, checked in this order, each failure → HTTP 403 with a reason and no MT5 trade call:
  1. `LFT_EXECUTION_ENABLED == "true"` (default: disabled);
  2. header `X-LFT-Execution-Token` equals `LFT_EXECUTION_TOKEN` (unset token = always rejected), constant-time compare;
  3. connected account `login@server` is in `LFT_EXECUTION_ALLOWED_ACCOUNTS` (comma list, e.g. `116728040@MetaQuotes-Demo`);
  4. account `trade_mode == DEMO` (never REAL/CONTEST);
  5. Python-local kill switch file `LFT_EXECUTION_KILL_FILE` (default `python-services/EXECUTION_KILL`) does NOT exist.
- `GET /execution/status` → `{enabled, token_configured, allowed_accounts, account_login, server, trade_mode, kill_file_present, allowed: bool, reasons: []}` (never returns the token).
- `POST /execution/order-check` body `OrderRequest` → `{client_order_id, ok, retcode, retcode_name, comment, margin, margin_free, balance, equity, request}` (MT5 `order_check`, no order placed).
- `POST /execution/orders` body `OrderRequest` → `ExecutionResult` (see below). Sequence: guards → duplicate lookup by
  client_order_id (positions, orders, history 7 days) → validate SL/TP present and on the correct side → `order_check` →
  `order_send` → verify the resulting position has the SL and TP → result.
- `GET /execution/orders/{client_order_id}` → `ExecutionResult` found by lookup (status `NOT_FOUND` if none). Used to
  resolve UNCERTAIN results; never place an order.

`OrderRequest = {client_order_id: str (^[A-Za-z0-9-]{8,24}$), symbol, side: BUY|SELL, volume: decimal, sl: decimal, tp: decimal, deviation_points: int (default 10), magic: int, expected_price: decimal|null}`
MT5 comment = `"LFT " + client_order_id` (≤ 31 chars). Market orders only (`TRADE_ACTION_DEAL`), filling mode from the symbol.

`ExecutionResult = {client_order_id, status: FILLED|PARTIAL|REJECTED|UNCERTAIN|DUPLICATE|NOT_FOUND|BLOCKED, retcode, retcode_name, broker_comment, order, deal, position_ticket, volume_requested, volume_filled, price, sl_on_position, tp_on_position, protection_verified: bool, server_time_raw, details: []}`
UNCERTAIN = timeout/exception/no result after `order_send`; the caller must look up before any retry.

## 5. Java contracts

Shared types: see section 2. Broker client (worker R): `PythonBrokerStateClient implements BrokerStateProvider` (HTTP/1.1,
timeouts, converts UTC↔raw with `BrokerTimeConverter`, throws `BrokerUnavailableException`).

Risk (worker R): `DefaultRiskEngine implements RiskEngine` (pure), `LiveRiskGateway implements RiskGateway`
(builds `RiskContext` from `BrokerStateProvider` + `KillSwitch`; fail closed). Parameters `@ConfigurationProperties("lft.risk")`.
Strategy adapter: `TradeIntents.fromCandidate(StrategyDecision, candidateRef)`.

Endpoints (JWT, `ApiResponse` envelope):

| Endpoint | Owner |
|---|---|
| `GET /api/v1/broker/account`, `GET /api/v1/broker/positions`, `GET /api/v1/broker/deals?from&to` (UTC ISO), `GET /api/v1/broker/symbols/{symbol}/spec` | R |
| `GET /api/v1/risk/config`, `GET /api/v1/risk/exposure` (open risk, per-currency exposure, daily P/L, limits used), `POST /api/v1/risk/evaluate` (dry run for a TradeIntent; nothing stored) | R |
| `GET /api/v1/risk/kill-switch`, `POST /api/v1/risk/kill-switch` `{engaged, reason}`, `GET /api/v1/risk/decisions?limit` (persisted history) | integration |
| `POST /api/v1/backtests` (run), `GET /api/v1/backtests`, `GET /api/v1/backtests/{id}` | B |
| `GET /api/v1/market/data-health`, `GET /api/v1/market/ticks/{symbol}` (UTC with ms + raw) | D |
| `GET /api/v1/candidates?status&limit`, `GET /api/v1/candidates/{id}` (with events, risk decision, execution records), `POST /api/v1/candidates/{id}/cancel` | integration |
| `GET /api/v1/scanner/status`, `GET /api/v1/scanner/runs?limit`, `POST /api/v1/scanner/run` | integration |
| `GET /api/v1/execution/status`, `POST /api/v1/execution/candidates/{id}/execute` (403 while disabled) | integration |
| `GET /api/v1/system/monitor` | integration |
| existing: `/api/v1/strategies/**`, `/api/v1/market/**`, `/api/v1/analysis/**`, `/api/v1/system/health` | — |

Response shapes are the Java records returned by each controller; workers document theirs in their final report.

## 6. Lifecycle (integration owner)

States: `CREATED → RISK_APPROVED | RISK_REJECTED`; `RISK_APPROVED → EXECUTION_PENDING | EXPIRED | CANCELLED`;
`EXECUTION_PENDING → EXECUTED | FAILED | EXECUTION_PENDING (uncertain, awaiting lookup)`; `CREATED → EXPIRED | CANCELLED`.
Uniqueness: one candidate per (strategy_id, symbol, signal_timeframe, signal_bar_open_utc). Events are append-only
(DB trigger forbids UPDATE/DELETE). Candidates expire when the next signal-timeframe bar closes.
