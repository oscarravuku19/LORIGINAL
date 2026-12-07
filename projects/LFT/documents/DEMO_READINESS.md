# LFT Demo Trading Readiness (execution is DISABLED)

Status 2026-12-07: the pipeline MT5 → Python → Java strategy → risk gateway → lifecycle → demo execution → MT5 is
implemented and tested with mocks and on `lft_test`. **No order has ever been placed. Execution is off by default in
both Java and Python, and the kill switch starts ENGAGED.** Nothing in this document has been run.

## 1. Independent locks (all must be opened deliberately; any one closed = no order)

| # | Lock | Default | Where |
|---|------|---------|-------|
| 1 | Java permission `lft.execution.demo-orders-enabled` | `false` | Java config / env `LFT_EXECUTION_DEMO_ORDERS_ENABLED` |
| 2 | Java allow-list `lft.execution.allowed-accounts` (`login@server`) | empty | Java config |
| 3 | Shared token `LFT_EXECUTION_TOKEN` (same value both sides, never logged) | unset | env (Java binds `lft.execution.token`) |
| 4 | Python permission `LFT_EXECUTION_ENABLED=true` | unset | Python env |
| 5 | Python allow-list `LFT_EXECUTION_ALLOWED_ACCOUNTS` | unset | Python env |
| 6 | Account `trade_mode == DEMO` (checked by Java and Python) | — | MT5 |
| 7 | Central kill switch released (`POST /api/v1/risk/kill-switch {engaged:false, reason}`) | ENGAGED | lifecycle DB |
| 8 | Python kill file absent (`python-services/EXECUTION_KILL`) | absent | file |
| 9 | Candidate RISK_APPROVED and a fresh PRE_EXECUTION risk approval | — | risk gateway |
| 10 | Manual request per candidate (`POST /api/v1/execution/candidates/{id}/execute`); the scanner never executes | — | operator |

## 2. Blockers before authorisation (must be resolved first)

1. **Strategy/risk R:R conflict**: the strategy sets TP at exactly 2.0 R from the bar close; the risk gateway measures R:R from
   the live ask/bid, so spread makes almost every candidate fail `reward-risk` (backtest: 1 847 of 2 042 EURUSD rejections).
   Decide: strategy target > risk minimum (e.g. 2.2 R), or risk minimum measured differently. Do not lower the 2:1 control silently.
2. **Peak-drawdown latch**: `maxPeakDrawdownPercent` 5 % stops all trading permanently once breached (no reset rule). Decide the
   reset/acknowledgement procedure.
3. **2026 DST mismatch weeks** (documents/DATA_RELIABILITY.md §3) contradict the EU rule; resolve before S5 and before trusting
   bars from 2026-W11/W44.
4. **Backtest evidence is weak**: 2024-01..2026-11, fixed spec approximations; EURUSD/GBPUSD/USDJPY negative, XAUUSD PF 1.18
   (169 trades) — not evidence of profitability. Run backtests with live specs and decide whether to proceed at all.
5. **Production deployment** of V9 (+ V10 if lifecycle persistence is wanted on `lft_db`) needs its own approval, a fresh backup
   and `lft.flyway.production-approved=true`; the guard refuses `db/migration-test` on `lft_db` in all cases. V10 would have to be
   moved to `db/migration` for production.
6. Peak equity for the drawdown check is in memory only (resets on restart).

## 3. Controlled demo-only verification procedure (to run only after explicit authorisation)

1. Confirm `GET /api/v1/system/monitor` all UP, `GET /api/v1/execution/status` shows account `116728040@MetaQuotes-Demo`,
   `trade_mode DEMO`.
2. Back up `lft_test` (or the target DB) and record counts.
3. Set the locks 1–5 for ONE session in the shells that start Java and Python; restart both; verify status shows
   `executionPossible: true` only after releasing the kill switch (7).
4. Wait for (or create via scan) a RISK_APPROVED candidate; review it in Trade Operations; execute it manually once.
5. Verify: execution response FILLED with `protection_verified: true`; MT5 position has SL and TP equal to the request;
   `GET /api/v1/broker/positions` shows it; candidate EXECUTED with events; journal line in `python-services/data/execution_journal.jsonl`.
6. Repeat the same execute call: it must be refused (idempotency) with no second order.
7. Engage the kill switch; an execute attempt must return 403.
8. Close the test position manually in MT5; unset all locks; restart; confirm `executionPossible: false`.
