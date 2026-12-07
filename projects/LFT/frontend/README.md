# LFT Frontend — Supervision Console (Phase 1)

Read-only supervision dashboard for LORIGINAL Forex Trader. LFT does the analysis and (in future) the trading;
this frontend shows what it sees, decides and does. It contains **no order entry, no execution controls, no
manual charting and no risk-setting controls**.

## Stack

React 19 · TypeScript (strict) · Vite 7 · Tailwind CSS 4 · React Router 7 · TanStack Query 5 · Axios · Recharts 3 ·
Lucide icons · Vitest + Testing Library.

## Run locally

Prerequisites: Node 20+ (tested on Node 26), the Java backend on `:8080`, the Python service on `:8000`.

```powershell
cd frontend
npm.cmd install          # use npm.cmd if PowerShell blocks npm.ps1
npm.cmd run dev          # http://localhost:5173
npm.cmd test             # unit/component tests
npm.cmd run build        # type-check + production build to dist/
```

The backend CORS default (`lft.cors.allowed-origin=http://localhost:5173`) already matches the dev server.

### Dev proxy

The browser only talks to `localhost:5173`. Vite forwards:

| Browser path | Target | Notes |
|---|---|---|
| `/api/**`, `/actuator/**` | Java `:8080` | JWT-protected API |
| `/py/**` | Python `:8000` (prefix stripped) | GET only, read-only checks: `/health`, `/mt5/status`, `/ticks/{symbol}` |

The Python service's CORS only allows `:8080`, so direct browser calls would fail; the proxy is server-side.
An unreachable backend is reported as **502** with a JSON message (instead of Vite's default 500) so the UI shows
"unreachable" rather than "server error". For production, serve `dist/` behind a reverse proxy with the same
routes, or set `VITE_API_BASE_URL`. See `.env.example`. Never put secrets in `VITE_*` variables.

## Structure

```
src/
  app/            App, router (lazy routes), QueryClient
  components/
    layout/       AppShell, Sidebar, TopBar, nav registry (add modules here)
    ui/           Card, Metric, StatusBadge, States (Loading/Error/Empty/Unavailable/Freshness), Notice, ErrorBoundary, Controls
    tables/       DataTable
    charts/       CandleChart, IndicatorChart (read-only)
    dashboard/    Watchlist, ActivityFeed
  domain/         status derivation (execution safety), activity-event derivation
  features/       auth, overview, market-intelligence, strategies, trade-operations, risk, performance, system-monitor, audit, settings
  hooks/          TanStack Query hooks, activity hooks
  lib/            env, http (Axios + auth interceptors), tokenStore, errors, apiStatus
  services/       typed API functions (GET only, plus auth)
  types/          DTO mirrors of the Java/Python contracts
  utils/          formatting
```

## Authentication

Backed by the existing endpoints: `POST /api/v1/accounts/{register,login,refresh,logout}`, `GET /api/v1/accounts/me`.

- **Access token** (15 min): kept in memory only, sent as `Authorization: Bearer`.
- **Refresh token** (7 days, rotated on every use): kept in **sessionStorage** for the current tab.
- Proactive refresh 60 s before expiry; on any 401 the client performs **one** single-flight refresh and retries.
  Requests that were already in flight when another request rotated the token are retried with the new token
  instead of refreshing again (the backend revokes the whole token family on refresh-token reuse).
- A rejected refresh (revoked/expired/reused) ends the session and returns to the login page with a
  "session expired" notice. A refresh that fails because the backend is unreachable keeps the session.
- 403 shows a permission error and does not sign the user out.
- Logout revokes the refresh token server-side, then clears local state and the query cache. The access token
  remains valid until it expires (backend behaviour).

**Limitation — not equivalent to HttpOnly cookies.** The backend returns both tokens in the JSON body and does
not set cookies (`allowCredentials=false`), so HttpOnly cookies are not available. Any script running on this
origin (XSS) could read the refresh token from sessionStorage. Mitigations in place: no third-party scripts,
no `dangerouslySetInnerHTML`, tokens never logged or put in URLs, `Referrer-Policy: no-referrer`. Recommended
backend follow-up: issue the refresh token as an `HttpOnly; Secure; SameSite=Strict` cookie scoped to
`/api/v1/accounts/refresh`, and add a strict Content-Security-Policy in production.

## Data sources and honesty rules

Every value comes from a real endpoint, or is shown as **N/A / Not available from backend** with the planned
integration boundary. There is **no mock data** in this release.

| Area | Source |
|---|---|
| Java health | `GET /api/v1/system/health` |
| Python + MT5 (as seen by Java), last sync | `GET /api/v1/market/status` |
| Python health, MT5 server name, live bid/ask | `/py/health`, `/py/mt5/status`, `/py/ticks/{symbol}` (account login is discarded) |
| Database | `GET /actuator/health` → `components.db` when exposed; otherwise labelled UNKNOWN |
| Instruments | `GET /api/v1/market/instruments` |
| Candles | `GET /api/v1/market/candles/{symbol}` |
| Classifications, EMA/RSI/ATR/ADX/DI, swings, S/R | `GET /api/v1/analysis/{symbol}/…` |
| Background jobs | `GET /api/v1/market/backfill` |
| Activity feed / audit | Derived from the above plus service state changes observed by the browser |

Execution is always displayed as **DISABLED**. The only way it can change is a future backend field that
explicitly reports execution as enabled (`domain/status.ts`, covered by tests).

**Timestamp caveat.** Phase 0 found that stored MT5 times are broker server time (EET/EEST) labelled as UTC.
The UI shows a banner on market views; times are 2–3 h ahead of true UTC until the approved conversion ships.

## Not available yet (integration boundaries)

Account balance/equity/margin/P&L · trading engine state · positions, orders, trade history · signals and
decision history · strategies · risk limits, exposure, risk gateway decisions, emergency shutdown ·
performance metrics · central audit/event API · trendlines, breakouts, market structure, patterns, entry/SL/TP.
