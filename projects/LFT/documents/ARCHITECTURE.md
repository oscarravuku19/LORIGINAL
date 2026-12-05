# LFT Architecture

## 1. Purpose

This document defines the intended component boundaries and communication paths for LORiginal Forex Trader (LFT). It is an architecture target, not a claim that every component is already implemented.

## 2. High-level components

```text
                 LFT Web Frontend
             (React / TypeScript - planned)
                         |
                      HTTPS
                         |
                 Java Spring Boot API
              /          |           \
         Accounts     Trading       Admin/API
             |           |
         PostgreSQL   Risk Gateway
                          |
                 Trading Coordinator
                          |
                Python Service Layer
                 /              \
          Market Analysis      MT5 Adapter
                                    |
                              MetaTrader 5
                                    |
                               Broker server

          AI Research Service (planned)
             |                 |
       Strategy documents   News/context
             |
       Reviewed strategy artefacts
```

## 3. Component responsibilities

### 3.1 Frontend

Planned responsibilities:
- User sign-in and account screens.
- Dashboard and instrument watchlists.
- Interactive price charts.
- Display FVG, BOS, CHoCH, liquidity and other analysis annotations.
- Strategy configuration and status.
- Risk settings and trading controls, subject to server-side authorization.
- Open positions, orders, trade history and analytics.
- Explain why a signal was accepted or rejected.

The frontend must not hold database credentials, broker passwords or signing secrets. It must not make risk decisions authoritative on its own.

### 3.2 Java backend

The backend is the trusted application boundary. Intended responsibilities:
- REST API and request validation.
- User identity, authentication and authorization.
- Persistence and transaction management.
- Strategy and trading workflow coordination.
- Central risk-gateway invocation.
- Audit events and operational records.
- Communication with Python services.
- Administration and health endpoints.

### 3.3 Python services

Planned responsibilities:
- Quantitative calculations and selected market-analysis algorithms.
- Market-structure detection.
- MT5 terminal integration where the chosen deployment environment supports it.
- Strategy research utilities and data processing.
- Optional AI-related processing isolated from order authority.

Define explicit versioned service contracts. Do not allow Python services to write arbitrary trades directly to a broker without passing through the Java-controlled risk and execution workflow.

### 3.4 PostgreSQL

PostgreSQL is the persistent source of truth for LFT application records. It stores users, strategy metadata, trading records, risk decisions, analytics and audit data as those modules are implemented.

### 3.5 MT5 and broker

MT5 is the intended bridge to broker-provided market data and order execution. The exact integration method, terminal hosting model, supported operating system and broker constraints must be decided and tested before implementation.

## 4. Trade decision flow

The intended sequence is:

1. Market data is received and validated.
2. Analysis services calculate indicators and market structure.
3. A strategy evaluates the data and emits a structured signal.
4. The backend validates the signal's identity, instrument, timestamp and strategy version.
5. The central risk gateway checks account state, exposure, limits and trade parameters.
6. Rejected signals are recorded with a reason.
7. Approved signals are passed to the execution adapter.
8. The execution adapter submits an order to MT5.
9. Broker/terminal responses are reconciled with LFT order state.
10. Events and outcomes are persisted and displayed.

A strategy signal is not an order. A signal must never bypass risk approval.

## 5. Communication contracts

Use documented, versioned contracts between components:
- REST/JSON for browser-to-backend API calls.
- A documented internal HTTP or message contract between Java and Python services.
- A defined MT5 adapter interface.
- Explicit database ownership: each module should access only the tables it owns through its service/repository boundary.

Choose synchronous calls for operations requiring an immediate response. Consider a message broker only when there is a demonstrated need for asynchronous processing, buffering or event distribution.

## 6. Reliability and failure handling

The design must account for:
- Lost connection to MT5 or broker.
- Stale or missing market data.
- Duplicate signal or order submissions.
- Timeouts and uncertain execution outcomes.
- Backend or Python service restarts.
- Database unavailability.
- Partial fills and rejected orders.
- Clock drift and inconsistent timestamps.

Use unique client order identifiers/idempotency keys where supported. When execution status is uncertain, reconcile with MT5/broker state before retrying; never blindly resubmit an order.

## 7. Security boundaries

- External clients communicate with the backend over HTTPS.
- Secrets are kept outside source control.
- Services authenticate to each other.
- Broker credentials are isolated from LFT user passwords.
- Authorization is enforced by the backend.
- Risk checks are performed server-side.
- Audit records are written for sensitive actions.

## 8. Deployment topology

For development, components may run on one workstation. Production deployment should separate public API exposure from the MT5 terminal and internal services. The MT5 adapter should run in a supported, controlled environment with restricted network access and monitored credentials.

No production topology is finalized yet. Document the selected hosting provider, operating system, network boundaries, backups and recovery objectives before deployment.
