# LORiginal Forex Trader (LFT)

## 1. Project overview

LORiginal Forex Trader (LFT) is a planned automated trading platform for forex currency pairs and Gold. Its intended capabilities include market analysis, strategy evaluation, risk checks, trade execution through MetaTrader 5 (MT5), chart annotations, trade history and performance analytics.

## 2. Product goals

- Analyse supported forex instruments and Gold (FVG, BOS, CHoCH, liquidity, order blocks).
- Evaluate trading strategies and produce explainable signals.
- Apply a central risk gateway before any order is sent.
- Integrate with MT5 for market data and order execution.
- Display charts, annotations, signals and trade activity.
- Maintain auditable records of decisions, orders and outcomes.
- Support historical testing and performance analysis.
- Use AI as an optional research assistant, not as a risk or execution authority.

## 3. Technology

| Area | Technology | Status |
|---|---|---|
| Backend API | Java 21, Spring Boot 4.2 | Foundation + auth implemented |
| Build | Maven wrapper | Implemented |
| Database | PostgreSQL | Configured; `accounts` schema implemented |
| Migrations | Flyway | 4 migrations applied |
| Persistence | Spring Data JPA | Configured |
| Auth | Spring Security + JWT (JJWT 0.12.6) | Fully implemented |
| Trading services | Python | Planned |
| Frontend | React + TypeScript | Planned |
| Charts | TradingView Lightweight Charts | Planned |
| MT5 integration | MetaTrader 5 | Planned |
| Tests | JUnit 5, Mockito | Unit + web-layer tests |

## 4. Repository layout

```text
LFT/
├── documents/          — Architecture, API, security and development docs
├── backend/            — Java / Spring Boot application
│   ├── pom.xml
│   └── src/
│       ├── main/java/com/loriginal/lft/
│       │   ├── accounts/       — Users, auth, refresh tokens
│       │   ├── config/         — Security, CORS, password config
│       │   ├── security/       — JWT service, auth filter
│       │   ├── common/         — ApiResponse, GlobalExceptionHandler
│       │   ├── system/         — Health endpoint
│       │   └── ...             — market, strategies, trading, risk (scaffolded)
│       ├── main/resources/
│       │   ├── application.properties
│       │   └── db/migration/   — Flyway SQL migrations
│       └── test/
├── frontend/           — Planned (empty)
├── python-services/    — Planned (empty)
├── strategies/         — Planned (empty)
└── tests/              — Planned (empty)
```

## 5. Environment variables

| Variable | Required | Purpose |
|---|---|---|
| `LFT_DB_PASSWORD` | Yes | PostgreSQL `lft_app` password |
| `LFT_JWT_SECRET` | Yes | Base64-encoded JWT signing key (≥ 32 bytes) |
| `LFT_CORS_ORIGIN` | No | Allowed CORS origin (default: `http://localhost:5173`) |

### Generate a secure JWT secret

```powershell
[Convert]::ToBase64String([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
```

Set as a Windows user environment variable. Never commit it.

## 6. Local setup

**Prerequisites:** Java 21, PostgreSQL, Maven wrapper, `lft_db` database, `lft_app` role.

The required schemas must exist in the database before first run:

```sql
CREATE SCHEMA IF NOT EXISTS accounts;
CREATE SCHEMA IF NOT EXISTS market;
CREATE SCHEMA IF NOT EXISTS strategies;
CREATE SCHEMA IF NOT EXISTS trading;
CREATE SCHEMA IF NOT EXISTS risk;
CREATE SCHEMA IF NOT EXISTS analytics;
CREATE SCHEMA IF NOT EXISTS ai;
CREATE SCHEMA IF NOT EXISTS audit;
```

Grant `lft_app` usage and create privileges on the `accounts` schema (Flyway needs this for the first run).

**Run:**

```powershell
.\mvnw.cmd spring-boot:run
```

**Test:**

```powershell
.\mvnw.cmd test
```

**Build:**

```powershell
.\mvnw.cmd clean package
```

## 7. API surface (implemented)

| Method | Path | Auth | Purpose |
|---|---|---|---|
| `GET` | `/api/v1/system/health` | Public | Health check |
| `POST` | `/api/v1/accounts/register` | Public | Register user |
| `POST` | `/api/v1/accounts/login` | Public | Login, receive tokens |
| `POST` | `/api/v1/accounts/refresh` | Public | Rotate refresh token |
| `POST` | `/api/v1/accounts/logout` | Public | Revoke refresh token |
| `GET` | `/api/v1/accounts/me` | JWT | Current user profile |

See `documents/API.md` and `documents/AUTHENTICATION.md` for full details and examples.

## 8. Database migrations applied

| Version | Description |
|---|---|
| V1 | Empty baseline |
| V2 | `accounts.system_users` |
| V3 | `accounts.refresh_tokens` |
| V4 | `role` column + `updated_at` trigger on `system_users` |

## 9. Development principles

1. Keep modules separated by responsibility.
2. Security and risk controls are server-side; never trust the frontend alone.
3. Every future order must pass through the central risk gateway.
4. AI output is untrusted input that requires human validation.
5. Every trading decision must be explainable and auditable.
6. Add tests with each meaningful feature.
7. Use Flyway migrations for schema changes; never edit applied migrations.
8. Never enable live trading until risk controls, execution, monitoring and recovery are validated.
9. Never commit secrets.
