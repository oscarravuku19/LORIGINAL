# LFT Implementation Report

**Date:** 2026-12-06  
**Auditor:** Kiro (Lead Architect)  
**Scope:** Full codebase audit — backend, database, security, tests, python services, frontend, documentation.

---

## 1. What Is Implemented

### 1.1 Backend (Java 21 / Spring Boot 4.2.0)

| Component | Status |
|---|---|
| Spring Boot application entry point | ✅ Present (broken — see §3) |
| PostgreSQL datasource configuration | ✅ Env-var secrets, correct |
| Flyway migration baseline | ✅ V1 (empty, applied), V2 (`accounts.system_users`) |
| `accounts` schema user table | ✅ UUID PK, bcrypt hash, active flag, timestamps |
| `SystemUserRepository` (JPA) | ✅ findByEmail, existsByEmail |
| `SystemUserService.registerUser` | ✅ Email normalise, bcrypt-12, duplicate guard |
| `AuthService.login` | ✅ Email normalise, inactive guard, bcrypt verify, JWT issue |
| `AccountController` POST `/register` | ✅ Validation, 201 response |
| `AuthController` POST `/login` | ✅ Bad-credentials handling |
| `AuthController` GET `/me` | ✅ Reads live user, active guard |
| `JwtService` | ✅ HMAC-SHA via JJWT 0.12.6, expiry config |
| `JwtAuthenticationFilter` | ✅ Stateless Bearer filter, inactive guard |
| `SecurityConfig` | ✅ CSRF off, stateless, correct permit list |
| `PasswordConfig` | ✅ BCrypt strength 12 |
| `GlobalExceptionHandler` | ✅ Validation, conflict, generic |
| `ApiResponse<T>` envelope | ✅ success/error factories |
| `HealthController` GET `/api/v1/system/health` | ✅ |
| `WebConfig` | ✅ Stub — no CORS configured yet |
| `AuthServiceTest` | ✅ 4 unit tests (Mockito) |
| `SystemUserServiceTest` | ✅ 2 unit tests (real BCrypt-4) |
| `LftBackendApplicationTests` | ⚠️ Present but fails (broken pom + needs DB) |

### 1.2 Documentation

Nine markdown documents covering architecture, security, database, API, trading engine, AI system, authentication, development and a README.  
All are well-structured design intent documents; none claim full implementation.

### 1.3 Directory scaffolding

The following packages exist as empty directories:

- `market/` — controller, entity, service (all empty)
- `strategies/` — controller, entity, repository, service (all empty)
- `trading/` — controller, entity, repository, service (all empty)
- `risk/` — entity, service (all empty)
- `analytics/service` (empty)
- `ai/service` (empty)
- `audit/service` (empty)

### 1.4 Python services

The `python-services/` folder contains only a `.venv` directory. No Python source files exist yet.

### 1.5 Frontend

The `frontend/` folder is empty.

### 1.6 Strategies / Tests root folders

Both `strategies/` and `tests/` root folders are empty.

---

## 2. What Is Incomplete

| Area | Missing |
|---|---|
| JWT refresh tokens | No refresh endpoint, no revocation |
| Role-based authorization | All users get `ROLE_USER`; no ADMIN, no fine-grained permissions |
| CORS configuration | `WebConfig` is empty; any cross-origin request will be rejected |
| Rate limiting | No login throttle or abuse protection |
| Market data | No instruments, candles, ticks, nothing |
| Strategies | No entity, no repository, no service, no controller |
| Trading | No signal, order, position, fill entities or logic |
| Risk gateway | No entity, no service, no enforcement code |
| Audit service | No entity, no event writing |
| Analytics | No tables, no calculations |
| AI service | No implementation |
| MT5 integration | No adapter, no Python code |
| Backtesting | No code |
| Frontend | Nothing |
| Python services | Nothing |
| BCrypt byte limit enforcement | DTO caps at 72 characters but does not validate UTF-8 bytes |
| Account `updated_at` maintenance | Never updated after creation |
| `@GeneratedValue` on `SystemUser.id` | UUID assigned in Java but DB default also exists; minor duplication |
| Flyway schema creation | Schemas are listed in `spring.flyway.schemas` but `create-schemas=false` — schemas must be pre-created in the DB manually |
| Token blacklist / revocation | No mechanism to invalidate issued access tokens |

---

## 3. What Is Broken

### 3.1 Compilation failure — `UserDetailsServiceAutoConfiguration` (CRITICAL)

**File:** `LftBackendApplication.java`

```java
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
```

Spring Boot 4.x moved this class. The package no longer exists under `autoconfigure.security.servlet`. The build **fails to compile** as a result. No tests can run. No jar can be produced.

**Fix:** Remove the `exclude` annotation entirely. With `@EnableWebSecurity` and a custom `SecurityFilterChain` bean, Spring Boot 4 does not activate the default `UserDetailsService`, so the exclusion is unnecessary.

### 3.2 Invalid test dependencies in `pom.xml` (CRITICAL)

The following `<dependency>` artifacts in the `test` scope do not exist in Maven Central:

- `spring-boot-starter-actuator-test`
- `spring-boot-starter-data-jpa-test`
- `spring-boot-starter-flyway-test`
- `spring-boot-starter-validation-test`
- `spring-boot-starter-webmvc-test`

These are fabricated artifact IDs. Maven resolves them only because the Spring Boot BOM maps them to no-op stubs or they are missing from the local repository. The correct test dependency is `spring-boot-starter-test` (which includes JUnit 5, Mockito, AssertJ, MockMvc).

**Fix:** Replace all five with a single `spring-boot-starter-test` test-scope dependency.

### 3.3 `LftBackendApplicationTests` requires a live database

The `@SpringBootTest` context test will fail in CI or offline because Flyway runs against a real PostgreSQL instance. Without `@MockBean` or Testcontainers, this test cannot pass in a cold environment.

---

## 4. Security Weaknesses

| # | Issue | Severity |
|---|---|---|
| S1 | No CORS configured — `WebConfig` is empty. Cross-origin requests from the frontend will be blocked or uncontrolled. | Medium |
| S2 | No rate limiting on `/login` or `/register`. An attacker can enumerate passwords or flood registration. | Medium |
| S3 | Access tokens have no revocation mechanism. If a token is compromised, it remains valid until expiry. | Medium |
| S4 | No refresh-token rotation. Clients cannot stay logged in without re-authenticating after expiry. | Low-Medium |
| S5 | BCrypt input cap is 72 _characters_, not bytes. A multibyte password can silently truncate below the specified limit. | Low |
| S6 | Actuator `health` detail is `always`, which may expose datasource health, DB status etc. in production. | Low |
| S7 | `GlobalExceptionHandler` catches bare `Exception` and returns a generic message — good. But there is no structured logging to alert on unexpected errors. | Low |
| S8 | `JwtAuthenticationFilter` hardcodes `ROLE_USER` for every authenticated user. Future admin/operator roles require refactoring. | Low (future) |
| S9 | No HTTPS enforcement. The backend accepts plain HTTP. Must be configured before any non-local deployment. | Deployment risk |
| S10 | `.gitignore` does not cover `.env` files, `*.secret`, or `application-local.properties`. A developer could accidentally commit secrets in those common patterns. | Low |

---

## 5. Architecture Problems

| # | Issue |
|---|---|
| A1 | The `risk/` module has no implementation. The documented mandatory risk gateway does not exist. Any future trading code could bypass it. |
| A2 | The `AuthController` injects `SystemUserRepository` directly, breaking the service layer boundary. Database access belongs in services, not controllers. |
| A3 | `JwtAuthenticationFilter` injects `SystemUserRepository` directly. This creates a database hit on every authenticated request with no caching layer. |
| A4 | The `@SpringBootApplication` exclude approach for disabling `UserDetailsServiceAutoConfiguration` is fragile under version upgrades (already broken). |
| A5 | Flyway default schema is `accounts`, but Flyway also manages 7 other schemas. Schema ownership must be explicit and controlled. |
| A6 | No `@Version` or optimistic locking on `SystemUser`. Concurrent updates could silently lose data. |
| A7 | `updated_at` on `SystemUser` is set at creation but never maintained. |
| A8 | The pom has empty `<name/>`, `<description/>`, `<url/>`, `<connection/>` fields. Minor, but should be completed before release. |
| A9 | Spring Boot `spring-boot-starter-webmvc` is used. For REST-only APIs this is fine, but template/static folders should be removed to reduce surface area. |

---

## 6. Missing Tests

| Area | Missing tests |
|---|---|
| `JwtService` | No unit tests for token generation, expiry, tampering, invalid base64 key |
| `JwtAuthenticationFilter` | No tests for filter logic (missing/bad/expired tokens) |
| `AccountController` | No `@WebMvcTest` for HTTP contract, status codes, validation responses |
| `AuthController` | No `@WebMvcTest` for login flow, `/me` with/without auth |
| `HealthController` | No test |
| `GlobalExceptionHandler` | No test for each handler branch |
| Integration | No `@SpringBootTest` with Testcontainers for full register→login→me flow |
| Security | No test verifying protected routes reject unauthenticated requests |
| Risk gateway | Does not exist yet — no tests |
| Trading logic | Does not exist yet — no tests |

---

## 7. Recommended Implementation Order

The order below prioritises a stable, testable foundation before adding trading features. No live trading should be possible until the risk gateway is complete and validated.

### Phase 1 — Fix the broken build (immediately)

1. **Fix `LftBackendApplication.java`** — remove the broken `UserDetailsServiceAutoConfiguration` exclude.
2. **Fix `pom.xml`** — replace the five non-existent test starters with `spring-boot-starter-test`.
3. Verify unit tests `AuthServiceTest` and `SystemUserServiceTest` pass.

### Phase 2 — Harden authentication and security baseline

4. Configure CORS in `WebConfig` (locked to known frontend origin).
5. Add `JwtService` unit tests.
6. Add `@WebMvcTest` for `AccountController` and `AuthController`.
7. Add Testcontainers integration test for register → login → `/me` flow.
8. Add a `SecurityConfig` test verifying protected routes reject unauthenticated requests.
9. Add BCrypt byte-length enforcement (pre-hash UTF-8 byte check in `SystemUserService`).
10. Update `.gitignore` with `.env`, `*.secret`, `application-local.properties`.

### Phase 3 — User account completions

11. Add `updated_at` maintenance via JPA lifecycle events (`@PreUpdate`).
12. Add a `V3__add_user_roles.sql` migration and `role` column.
13. Add role-based authorization to `SecurityConfig`.
14. Add `/api/v1/accounts/logout` stub with server-side token tracking (simple blocklist).

### Phase 4 — Risk gateway (required before any trading)

15. Create `risk.RiskPolicy` entity and migration.
16. Create `RiskGateway` service with account-level checks (enabled flag, max risk per trade, daily loss limit).
17. Write comprehensive unit tests for every rejection rule.
18. Enforce gateway interface: no trade signal can be executed without calling `RiskGateway.evaluate()`.

### Phase 5 — Market data foundation

19. Create `market.Instrument` entity and `V4__create_instruments.sql` migration.
20. Create `market.Candle` entity and migration.
21. Add instrument and candle repository + service.
22. Add `GET /api/v1/market/instruments` endpoint.

### Phase 6 — Strategy management

23. Create `strategies.StrategyDefinition` entity, migration, service, and controller.
24. Add strategy enable/disable with risk gateway pre-check.
25. Write unit and integration tests.

### Phase 7 — Trading core (signal → risk → record)

26. Create `trading.Signal`, `trading.Order`, `trading.Position` entities and migrations.
27. Implement signal lifecycle: validate → risk gateway → persist approved/rejected state.
28. Add execution adapter interface (initially a no-op stub).
29. `live_trading_enabled` defaults to `false` and requires an explicit authorized action to change.

### Phase 8 — Python / MT5 adapter

30. Scaffold Python service with FastAPI or Flask.
31. Implement MT5 adapter for price data only (read-only first).
32. Define the Java ↔ Python HTTP contract.
33. Wire Python market data into the Java candle service.

### Phase 9 — Frontend

34. Bootstrap React/TypeScript with Vite.
35. Implement login, registration, session management.
36. Add instrument watchlist and candle chart component.
37. Add strategy list, signal history, risk dashboard.

### Phase 10 — Analysis, backtesting, AI

38. Implement BOS, CHoCH, FVG, liquidity detectors in Python.
39. Add chart annotation API endpoints.
40. Implement backtesting runner (paper only).
41. Add AI strategy extraction service (isolated, no trading authority).

---

## 8. Summary Table

| Domain | Implemented | Incomplete | Broken |
|---|---|---|---|
| Auth / User accounts | ✅ Core logic | Refresh, roles, rate limit | Build broken |
| JWT | ✅ Issue + validate | Revocation, refresh | Build broken |
| Database / Flyway | ✅ `accounts` schema | 7 schemas empty | — |
| Risk gateway | — | Entire module | — |
| Market data | — | Entire module | — |
| Strategies | — | Entire module | — |
| Trading engine | — | Entire module | — |
| Audit | — | Entire module | — |
| Python / MT5 | — | Entire module | — |
| Frontend | — | Entire module | — |
| Tests | ✅ 6 unit tests | Integration, controller, JWT, security | Context test needs DB |

---

## 9. Immediate Priority

**The most important next task is Phase 1: fix the broken build.**

The project does not compile. No tests run. No jar can be built. Until this is resolved, nothing else can be validated or developed.

The two changes are surgical and low-risk:
1. Remove the `UserDetailsServiceAutoConfiguration` exclude from `LftBackendApplication.java`.
2. Replace the five non-existent test starters in `pom.xml` with `spring-boot-starter-test`.

After those changes, the 6 existing unit tests should pass, confirming the core auth logic is sound. The build can then serve as the base for all subsequent work.
