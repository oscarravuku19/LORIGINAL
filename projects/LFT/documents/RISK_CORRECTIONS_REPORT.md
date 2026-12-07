# Critical Risk Corrections, Strategy Improvements and Backtest Validation — Final Report

Date: 2026-12-07 · Scope: requirement groups A–H plus §12, §13, §14, §19 (§15/§16 as recommendations).
Environment: branch `front-end-React-TypeScript`, commit `2942635` ("feat(analytics) ... phase 3 timestamp issue"), uncommitted programme work preserved. All changes in this pass are additional uncommitted edits on top.

**Safety state (unchanged by this work):** execution DISABLED on the Java side (`lft.execution.demo-orders-enabled=false`), the Python execution switch unset, kill switch ENGAGED (seeded by V10 on `lft_test`), production `lft_db` untouched (Flyway V8, candle/indicator counts verified before and after).

---

## A — R:R agreement between strategy, risk and execution (CRITICAL) — FIXED

**Defect.** The strategy computed TP from the signal-bar close; the risk engine measured R:R from the live ask (BUY) / bid (SELL). Any spread pushed R:R below the 2.0 minimum, so nearly every live candidate was rejected by `reward-risk` (1 847 of 2 042 EURUSD rejections in the previous backtest) while the strategy and the intent disagreed about the target.

**Fix.** New quote-aware preparation stage `risk/TradeIntentPreparer`, run by the `LiveRiskGateway` before the engine and by the backtester before the risk engine:

1. Quote validation (bid/ask positive, ask ≥ bid, tick size positive, optional 120 s quote-age rule using the MT5 tick time converted via `BrokerTimeConverter`).
2. Entry = ask for BUY, bid for SELL. The structural SL is kept and only aligned to the tick size away from the entry.
3. Entry deviation re-check: |entry − reference| ≤ `maxEntryDeviationFractionOfStop` × live stop distance. A quote that moved too far is REJECTED, never re-anchored.
4. Live stop distance must be positive and ≤ the strategy's `maxStopDistance` hint (3.0 ATR); a missing hint is rejected (fail closed, no guessing).
5. Target multiple k = max(strategy `rewardRiskRatio`, risk `minRewardRisk`); TP = entry ± k × live stop distance, aligned to the tick size AWAY from the entry, so rounding can only increase R:R.

The strategy now publishes the hints (`risk.reward_risk_target`, `risk.max_stop_distance`) in the decision; `TradeIntents.fromCandidate` and the new `CandidateRepository.intentOf` (reads the stored decision JSON) pass them through. The prepared intent is what `DefaultRiskEngine` independently re-validates and what execution sends; nothing is mutated after approval. `RiskDecision` now carries the validated `entryPrice`, `stopLoss` and `takeProfit`, and `ExecutionService` refuses to send anything that does not match them.

`minRewardRisk` was NOT lowered (2.0 stands); the conflict is resolved by deriving the target from the executable entry instead.

Tests: `TradeIntentPreparerTest` (13), updated `StrategyToRiskIntegrationTest` (5, including the former spread failure now passing), `RiskControllerTest` (2 new), `LiveRiskGatewayTest` updated.

## B — Pullback episode / structural extreme (CRITICAL) — FIXED

**Defect.** The structural low/high was the extreme over the whole lookback window, so an old, unrelated deep bar set the stop.

**Fix.** `TrendPullbackStrategy.findEpisode` (documented in the Javadoc, version bumped to 1.1.0):

- A bar TOUCHES when its low (BUY) is within `pullbackToleranceAtr` × ATR of that bar's pullback EMA, or the mirror for SELL.
- The episode ENDS at the most recent touching bar among the bars before the confirmation bar; the confirmation bar may touch, but a confirmation-bar-only touch is not a pullback.
- The episode STARTS at the oldest bar of the contiguous touching run. If the run reaches the window start, the bar before the window must exist, have an EMA value and not touch; otherwise the setup is rejected as ambiguous (incomplete episode).
- The structural extreme is taken from the episode start through the confirmation bar only; older bars are ignored.

`pullbackLookbackBars` is now validated in 2..50 (the confirmation bar is the latest bar, so a window of 1 can never contain a pre-confirmation touch) and timeframes are validated against the supported set with trend > signal.

Tests: 8 new cases in `TrendPullbackStrategyTest` (old unrelated deep low ignored, one-episode multi-touch, confirmation-only, window-edge ambiguity, bounded full-window, insufficient bars, missing EMA inside the window, published hints).

## C — Position sizing (CRITICAL) — FIXED

- Risk budget = equity × `riskPerTradePercent` / 100; loss per lot = stopDistance / `trade_tick_size` × `trade_tick_value_loss`.
- The `trade_tick_value` fallback is now only accepted when it can be validated against `tick_size × contract_size` (profit currency = account currency, or via the mid for base = account currency) within 2 %; otherwise the spec is rejected (see `RiskMath.tickValueFallbackProblem`). Cross-currency instruments without a loss tick value are rejected, not guessed.
- Volume is rounded DOWN to the step, capped at `volume_max`, then reduced step by step until its rounded-UP risk fits the budget; the volume is never rounded up.
- A new explicit rejection when the minimum lot alone exceeds the budget ("minimum lot X would risk Y > risk budget Z (not rounded up)").

Tests: `DefaultRiskEngineTest` min-lot and budget cases, EURUSD/USDJPY/XAUUSD sizing (existing + updated), `CurrencyExposureTest` rate derivation.

## D — Currency exposure model (HIGH) — FIXED

**Defect.** The full trade risk was added to both currency legs regardless of direction, and existing positions' legs were valued with the new trade's risk.

**Fix.** `risk/CurrencyExposure`: for each position (existing or new), two legs are computed with direction (BUY: LONG base / SHORT quote; SELL mirrored), a notional in account currency (volume × contract × price × implied profit-currency rate = `tick_value / (tick_size × contract)`) and the position's own stop risk. The concentration rule compares, per currency and direction, the existing same-direction risk + the new risk against `maxCurrencyOpenRiskPercent`; opposite-direction risk is reported but never netted (conservative). Any leg that cannot be valued (missing rate, contract, currencies, unknown risk) makes the whole check fail with "cannot evaluate"; missing is never zero.

Tests: `CurrencyExposureTest` (9) plus engine-level opposite-direction and shared-currency cases.

## E — Unknown risk data (HIGH) — FIXED

New `risk/RiskValue` (CALCULATED / ZERO / UNKNOWN / UNAVAILABLE / INVALID). `newRisk` when unsized is `UNKNOWN` and every dependent check (`aggregate-open-risk`, `currency-exposure`, `daily-loss`) fails with "cannot evaluate" instead of counting 0. Equity, day-start balance, realized P/L and floating P/L follow the same pattern. `peakEquity` unknown remains explicitly "not evaluated" (recorded, not guessed).

## F — Open-position and daily-loss safeguards (HIGH) — FIXED

- `LiveRiskGateway.realizedPnl` now counts: closing deals (profit + commission + swap + fee), ENTRY commissions/fees on opening trade deals, and cost deals (CHARGE/COMMISSION*/INTEREST); deposits (BALANCE/CREDIT/BONUS/CORRECTION) are excluded. A missing profit on a counted deal still fails closed.
- `daily-loss` requires every input explicitly: day-start balance (INVALID if ≤ 0), realized P/L, and per-position floating profit AND swap; any missing field is a named "cannot evaluate" failure. The limit uses the UTC-day start balance, which is recomputed on every evaluation from balance − realized-today (restart-safe).
- Position-count, per-instrument, aggregate-open-risk and currency-exposure limits all run on the same account-currency risk values; open positions without a usable stop or spec fail the aggregate and currency checks closed.

## G — Execution-time kill switch and authorization (CRITICAL) — FIXED

`ExecutionService.execute` now, in order: permission + token → kill switch read → candidate state/expiry → account (DEMO + allow-list) → fresh PRE_EXECUTION risk evaluation → **authorization**:

- the approval must match the candidate (symbol, side) and carry validated entry/SL/TP/volume, and be at most 10 s old;
- the approved SL must not be looser than the candidate's structural stop by more than one tick;
- the quote is re-read: deviation from the approved entry within the risk limit and live R:R still ≥ minimum, else "quote moved";
- the account is re-read: same login@server, DEMO, trading allowed;
- a short-lived in-memory `ExecutionAuthorization` (TTL 5 s) binding exactly the values that may be sent, with a full audit payload recorded in the EXECUTION_PENDING transition event;
- kill switch re-read before the request is recorded (engaged or unreadable → refuse, nothing recorded);
- idempotency (deterministic client order id);
- final gate immediately before `client.send`: kill switch read once more + authorization not expired; otherwise the candidate goes FAILED with nothing sent, and the order request carries `expected_price` so the Python service also enforces the deviation.

No atomicity with the broker is claimed (documented); the remaining window is covered by the Python guards and the order deviation limit. `ExecutionService.status()` unchanged in meaning (`executionPossible` still requires every Java-side gate).

Tests: `ExecutionServiceTest` rewritten (19) including engaged-after-approval, unreadable kill switch (both reads), final-gate engaged/unreadable, stale/altered/mismatched approval, looser SL, moved quote, changed account mode, idempotency, and the mocked successful send.

## H — Backtest realism (CRITICAL) — FIXED (re-run pending)

`BacktestEngine`/`BacktestReport` changes:

- The candidate intent now goes through the same `TradeIntentPreparer` (when the risk engine is the real `DefaultRiskEngine`), using the simulated executable quote (bid = next bar open, ask = bid + bar spread), so live and backtest preparation agree; rejections are recorded with stage `PREPARATION`.
- Swap: `BacktestParams.swapPerLotPerNight` (per symbol, long/short, account currency, ASSUMED constants). Every weekday 21:00 UTC rollover crossed while open charges the rate per lot, Wednesday counts 3 nights. Without rates the report labels swap NOT MODELLED, sets `costs.complete=false` and warns "INCOMPLETE COST DATA".
- Per-trade cost breakdown: spread (BUY on entry, SELL on exit), commission, swap, slippage (entry + SL/market exits; TP exact); `CostSummary` totals, average holding hours and average planned reward:risk.
- Per-side (BUY/SELL) metrics breakdown, per-month and per-instrument breakdowns (existing), rejection counts by stage and failed check, spread-mode/zero-spread cost labelling, stop-level check via the risk engine's `stops-level` rule (freeze level documented as not modelled).
- Assumptions updated (no-freeze, MtM ignores accrued swap, peak-drawdown latch documented).

Tests: 5 new `BacktestEngineTest` cases (swap nights + Wednesday×3, missing-swap labelling, cost totals, per-side breakdown) plus the existing 23 preserved.

## §12 — TrendPullbackParameters review

Validated at construction: timeframes supported and trend > signal; `trendFastEma < trendSlowEma`; `pullbackLookbackBars` 2..50; RSI ranges 0..100 ordered; `0 < minStopAtr ≤ maxStopAtr`; bars-to-fetch ≥ indicator minima and ≤ 5000; tolerances non-negative. Defaults are unchanged (deliberately no silent change). Recommended changes, to be evaluated by backtest, NOT applied:

| Parameter | Current | Proposed (test first) | Rationale |
|---|---|---|---|
| `rsiBuyMax` / `rsiSellMin` | 70 / 30 | 65 / 35 | avoid late entries |
| `pullbackToleranceAtr` | 0.25 | 0.20 | tighter episode definition |
| `maxStopAtr` | 3.0 | 2.5 | cap the worst R:R geometry |
| `minTrendBars` (H4 fetch) | 300 | 400 | more stable EMA200 |

## §13 — PersistentKillSwitch review

- Fail-closed preserved: no row or any read error → ENGAGED.
- Writes are serialised with a transaction-scoped advisory lock (`pg_advisory_xact_lock`), so the highest id is always the last committed state.
- `engage`/`release` INSERT must report exactly 1 row, then the state is read back; a failed insert, a wrong row count or a read-back that contradicts the request throws `KillSwitchWriteException`, and the API maps it to 503 — a failed insert can never be reported as a successful release.
- Input bounds: non-blank reason ≤ 500 chars, actor ≤ 64 chars.
- Index: the PK covers the latest-row lookup (`ORDER BY id DESC LIMIT 1`); no extra index needed.
- Authorization/audit: only the JWT-protected controller writes; every state change is an immutable, append-only row (update/delete blocked by trigger), and `LifecycleDatabaseIntegrationTest` verifies the trigger.

## §14 — Test evidence

(command outputs appended below after the run)

## §15 — Recommendations (not implemented, as instructed)

1. Walk-forward testing: rolling in-sample/out-of-sample windows (e.g. 6 months train, 1 month test) before any parameter change is adopted; the current single-window backtest can only reject, not validate.
2. Regime filter: gate the trend rule on realised-volatility or ADX regime (the current EMA alignment is weak in ranges).
3. News filter: block entries ±30 min around high-impact economic calendar events; the current session block (21:00–23:00 UTC) only covers rollover.
4. Strategy-specific risk profiles: `lft.risk` is global; per-strategy `riskPerTradePercent` (e.g. lower for trend-pullback V1 given the observed PF < 1) would stop one strategy consuming the whole daily budget.
5. Instrument-level controls: per-symbol daily loss and exposure caps (currently only per-currency risk and per-instrument position count).
6. Observability: metrics (Micrometer) for risk rejections by check, preparation rejections, authorization refusals and kill-switch reads; structured logs already exist.

## §19 — Startup sequence, health states and scripts

Verified order: PostgreSQL (5432) → Python/uvicorn (8000, MT5 terminal must be logged in) → Spring backend (8080; default config targets `lft_db`, which the migration guard blocks for the V10 test migrations — the start script therefore defaults `SPRING_DATASOURCE_URL` to `lft_test` and refuses `lft_db`) → frontend (5173).

- `scripts/lft-check.ps1` — read-only component check with the STARTING / HEALTHY / DEGRADED / UNAVAILABLE / BLOCKED vocabulary, health URLs and troubleshooting; exit 1 when anything is UNAVAILABLE.
- `scripts/lft-start.ps1` — per-component or all; refuses duplicate instances (port checks), requires `LFT_DB_PASSWORD` from the environment (never stored), defaults the backend to `lft_test` and refuses `lft_db`; optional `-WaitForHealth` polling.
- `scripts/lft-stop.ps1` — stops only PIDs it recorded (no name/pid guessing); PostgreSQL only with `-IncludePostgres`.

Backend `SystemMonitorController` now reports components with the §19 states (execution BLOCKED while disabled, kill switch BLOCKED when engaged, database DEGRADED without V10 tables, MT5 DEGRADED when the terminal is disconnected but Python is up) plus `systemState` and `tradingReady` (true only when execution is fully unblocked AND MT5 healthy). The frontend maps STARTING/BLOCKED, shows backend, Python and MT5 separately, and the monitor shows "Trading ready: No — execution is disabled or blocked" unless the backend reports otherwise. The execute-button path was already gated on `executionPossible`.

Health endpoints: backend `GET /api/v1/system/health` (200 `{"status":"UP",...}`), monitor `GET /api/v1/system/monitor`, Python `GET /health`, MT5 via `GET /mt5/status` on the Python service.

## §17.7 — Risk review of the changes themselves

- The preparer is pure and additive; the engine still re-validates everything, so a preparer bug cannot bypass risk.
- The authorization is in-memory by design (documented non-atomicity); its TTL (5 s) and the approval freshness (10 s) bound the race window, and the Python-side guards plus `expected_price` remain in force.
- Sizing only got stricter (never rounds up; validated fallback only).
- No migration was added (V10 unchanged, `lft_test` only).
- Execution remains disabled; kill switch remains ENGAGED; production untouched.

## §17.9 — Outstanding / not completed

- The live-data backtest re-run (EURUSD, GBPUSD, USDJPY, XAUUSD with live specs, swap rates still to be supplied) is queued in this session; until it completes the previous numbers stand (24 trades ALL, 4.17 % win rate, PF 0.085, −5.06 %, peak-drawdown latch) and no comparison claim is made.
- Swap rates for the backtest need real per-symbol values (MetaQuotes-Demo triple-swap Wednesday); currently unlabelled costs are explicit but not modelled.
- Cross-currency exposure conversion still relies on the spec-implied rate (tick_value/(tick_size × contract)); a dedicated FX rate source would improve precision.
- `AuthControllerTest` (10 errors) and `SystemUserServiceTest` (1 failure) were already failing before this work (missing bean / bcrypt limit) and remain out of scope.
