# LORiginal Forex Trader (LFT)

## 1. Project overview

LORiginal Forex Trader (LFT) is a planned automated trading platform for forex currency pairs and Gold. Its intended capabilities include market analysis, strategy evaluation, risk checks, trade execution through MetaTrader 5 (MT5), chart annotations, trade history and performance analytics.

LFT is being developed as a modular application. The current foundation includes a Java/Spring Boot backend and PostgreSQL database. Python trading services and the user-facing frontend are planned components; they must not be described as operational until implemented and tested.

## 2. Product goals

- Analyse supported forex instruments and Gold.
- Identify market structure and price-action concepts such as Fair Value Gaps (FVG), Break of Structure (BOS), Change of Character (CHoCH), liquidity areas and order blocks.
- Evaluate trading strategies and produce explainable signals.
- Apply central risk checks before any order can be sent.
- Integrate with MT5 for market data and, once implemented, order execution.
- Display price data, annotations, signals and trade activity on charts.
- Maintain auditable records of decisions, orders, executions and outcomes.
- Support historical testing and performance analysis.
- Use AI as an optional research assistant for strategy-document extraction and news/context analysis, not as a replacement for deterministic controls.

## 3. Technology direction

| Area | Technology | Status |
|---|---|---|
| Backend API | Java 21, Spring Boot | Foundation implemented |
| Build | Maven wrapper | Implemented |
| Database | PostgreSQL 18 | Local database configured |
| Schema migrations | Flyway | Configured and migrations applied |
| Persistence | Spring Data JPA / Hibernate | Configured |
| Password hashing | Spring Security BCrypt | Registration implemented |
| Authentication | Spring Security; JWT planned | Initial security configuration only |
| Trading/quantitative services | Python | Planned |
| Frontend | React and TypeScript | Planned |
| Charts | TradingView Lightweight Charts | Planned |
| Broker terminal integration | MetaTrader 5 | Planned |
| Automated tests | JUnit 5, Mockito | Initial service tests passing |

Versions and dependency choices should be checked against `pom.xml` and the actual deployment environment before release.

## 4. Repository layout

The intended LFT project layout is:

```text
LFT/
├── README.md
├── ARCHITECTURE.md
├── DATABASE.md
├── API.md
├── SECURITY.md
├── TRADING_ENGINE.md
├── AI_SYSTEM.md
├── DEVELOPMENT.md
├── backend/
│   ├── pom.xml
│   └── src/
│       ├── main/
│       │   ├── java/
│       │   └── resources/
│       │       └── db/migration/
│       └── test/
├── frontend/
├── python-services/
├── strategies/
├── documents/
└── tests/
```

Some directories are placeholders for planned components. Keep this document aligned with the actual repository.

## 5. Backend responsibilities

The Java backend is intended to own the public application API, account lifecycle, authorization, persistence, orchestration, risk-gateway coordination, audit trail and communication between application components.

Python services are intended for selected market-analysis, quantitative and MT5-adapter tasks. The frontend is intended to present charts, account settings, strategies, controls and trading activity.

## 6. Database domains

The local database `lft_db` has these schemas:

| Schema | Intended responsibility |
|---|---|
| `accounts` | LFT application users and account security |
| `market` | Instruments, market data and related metadata |
| `strategies` | Strategy definitions and versions |
| `trading` | Signals, orders, executions and positions |
| `risk` | Risk policies, limits and decisions |
| `analytics` | Performance metrics and reports |
| `ai` | AI-assisted research artefacts and metadata |
| `audit` | Security and operational audit records |

The current `accounts.system_users` table stores application-user information. The other domains are planned and should only be documented as implemented after their migrations and code exist.

## 7. Run the backend locally

Prerequisites:
- Java 21
- PostgreSQL 18 (or a compatible supported PostgreSQL version)
- The repository's Maven wrapper
- A local database named `lft_db`
- A PostgreSQL role named `lft_app` with the required schema privileges

Set the Windows user environment variable `LFT_DB_PASSWORD` to the password for `lft_app`. Do not put the password in source files or commit it.

From `backend/`:

```powershell
.\mvnw.cmd spring-boot:run
```

Run tests:

```powershell
.\mvnw.cmd test
```

Compile:

```powershell
.\mvnw.cmd clean compile
```

The backend currently listens on port `8080`, according to the local application configuration.

## 8. Current API surface

| Method | Path | Current purpose |
|---|---|---|
| `GET` | `/api/v1/system/health` | Application health response |
| `GET` | `/actuator/health` | Spring Boot health endpoint |
| `POST` | `/api/v1/accounts/register` | Register an LFT application user |

Registration currently validates the request, normalizes email to lowercase, hashes the password with BCrypt and persists the user. Duplicate email requests are rejected. The endpoint's observed responses are HTTP 201 for successful registration, HTTP 409 for a duplicate email and HTTP 400 for invalid input.

JWT login, refresh, logout and protected user workflows are not yet implemented.

## 9. Development principles

1. Keep modules separated by responsibility.
2. Make security and risk controls server-side; never trust frontend-only checks.
3. Route every future order through a central risk gateway.
4. Treat AI output as untrusted input requiring validation.
5. Make trading decisions explainable and auditable.
6. Add automated tests with each meaningful feature.
7. Use Flyway migrations for schema changes.
8. Never edit a migration that has already been applied to a shared or persistent database; create a new migration instead.
9. Clearly distinguish implemented, in-progress and planned capabilities.
10. Do not enable live trading until execution, risk controls, recovery, monitoring and test procedures have been validated.
