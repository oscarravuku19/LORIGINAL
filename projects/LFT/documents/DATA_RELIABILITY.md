# LFT Data Reliability (programme stage, 2026-12-07)

Evidence sources: read-only MT5 probes through the Python service (`%TEMP%\usdchf_probe.json`), the data-reliability
worker's DST probe over 2015–2026 EURUSD H1 history (`%TEMP%\d_dst_out.txt`), and backtest data coverage
(`%TEMP%\backtest_summary.md`). Nothing was written to any database.

## 1. USDCHF "stale" data

| Time (UTC) | Observation |
|---|---|
| 09:43 | Strategy scan: USDCHF H1/H4 STALE (latest completed bars Friday 2026-12-04 20:00/14:00 UTC); all other majors fresh. |
| 13:57 | USDCHF `symbol_info`: `visible=true, select=true, trade_mode=4 (FULL)`, tick time current, H1 bar 12:00Z completed, M1 current, spread 4 points. All other CHF crosses: `visible=false`, `time=0`. |

Cause (inferred, consistent with the evidence): USDCHF was not subscribed in the terminal's Market Watch when the day
started, so MT5 served its cached history (ending Friday) until the terminal synchronised the symbol after the
scanner's `symbol_select`. It recovered without intervention; no data were lost (MT5 now returns the full current day).
The data-quality layer behaved correctly: STALE → `DATA_NOT_VALID`, no signal.

Recommendation: select every configured scan symbol at Python service start-up and re-check freshness per instrument
(already enforced per scan); keep treating a first-scan STALE result as "not valid" rather than retrying silently.

## 2. Historical UTC candle availability (MetaQuotes-Demo, via MT5 history, converted with MQDEMO-EET-EU-v1)

| Symbol | H1 available | H1 bars | non-weekend gaps (H1) | H4 available | H4 bars |
|---|---|---|---|---|---|
| EURUSD | 2023-12-12 12:00Z .. 2026-12-01 | 18 405 | 11 | 2023-10-11 01:00Z .. 2026-11-30 | 4 875 |
| GBPUSD | 2023-12-12 12:00Z .. 2026-12-01 | 18 404 | 12 | 2023-10-11 .. 2026-11-30 | 4 875 |
| USDJPY | 2023-12-12 12:00Z .. 2026-12-01 | 18 406 | 11 | 2023-10-11 .. 2026-11-30 | 4 876 |
| XAUUSD | 2023-12-12 12:00Z .. 2026-12-01 | 17 365 | 615 (daily metals break) | 2023-10-11 .. 2026-11-30 | 4 856 |

(Counts are for the requested backtest window 2024-01-01..2026-12-01 plus warm-up; the terminal's local history depth
limits H1 to ~3 years. USDCHF/USDCAD/AUDUSD/NZDUSD were not part of the evidence run.) The DST probe read EURUSD H1
back to 2015-W01, so deeper history exists for some symbols.

Missing data in production `lft_db` (legacy EURUSD H1, unchanged): 2026-10-01 01:00 .. 2026-10-26 19:00 wall clock and
2026-11-05 05:00 .. 2026-11-06 03:00 wall clock. MT5 holds these bars; they can be re-ingested through S4 only after
S5 (the legacy series is write-blocked by design).

## 3. DST transition verification (broker server clock)

Method: for every week 2015–2026, the hour (server clock) of the last Friday H1 bar. FX closes at 17:00 New York. If the
server follows the EU rule, the last bar is at 23:00 server time in aligned weeks and at 22:00 in the 2–3 weeks per year
where the US is on DST but the EU is not ("mismatch weeks").

| Class | Weeks | Last Friday bar hour (server) |
|---|---|---|
| US standard / EU standard | 198 | 23 (197), 20 (1, holiday) |
| US DST / EU DST | 366 | 23 (365), 22 (1) |
| US DST / EU standard (mismatch) | 42 | 22 (40), **23 (2)** |

- 2015–2025: every mismatch week shows 22 → server offset followed the **EU** switch dates (supports MQDEMO-EET-EU-v1).
- **2026 exceptions: 2026-W11 (Fri 2026-03-13) and 2026-W44 (Fri 2026-10-30) show 23.** That is consistent with the
  server being on +3 h in those weeks (US-aligned), or with a session-time change; it is NOT consistent with the EU rule
  plus a 17:00 New York close. 2026-W12/W13 (March) show 22 again (EU rule).
- 2026-W44 is exactly the week of the 100 rule-sensitive legacy rows (2026-10-26 20:00 .. 10-30 23:00 wall clock).

Status: winter +2 h verified live; summer +3 h and EU switch dates strongly supported for 2015–2025; **2026 transition
weeks are contradictory**. Required before S5: resolve W11/W44 2026 with an independent source (broker statement or
live tick-vs-UTC residual check during the next mismatch week, 2027-03-14..03-28), and HOLD the 100 rule-sensitive
rows as LEGACY in S5 until then. Any S4-ingested bars from 2026-W11 and 2026-W44 may be off by 1 h if the server was +3 h.

## 4. Tick timestamps in Java

`GET /api/v1/market/ticks/{symbol}` (worker D, package `market.tick`) converts `time_msc` with the broker rule (millisecond
precision) and classifies FRESH/STALE/UNAVAILABLE/INVALID; `GET /api/v1/market/data-health` reports per-instrument tick and
H1/H4 freshness.

## 5. Remaining data risks

1. 2026 DST mismatch weeks (section 3) — blocks S5 for the rule-sensitive week and affects backtests in those weeks by ≤ 1 h.
2. Backtest P/L for non-USD-quote pairs uses a constant tick value (approximation).
3. MT5 local history depth (~3 years H1) limits backtest sample size.
4. Market Watch subscription state can make a symbol temporarily STALE after terminal start (section 1).
