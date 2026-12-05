# LFT Trading Engine

## 1. Purpose

The trading engine is intended to evaluate market data, generate strategy signals, apply risk controls and coordinate execution through MT5. This document describes the target design; the full trading engine is not yet implemented.

## 2. Design principles

- A strategy produces a signal, not an executable broker order.
- Every signal must pass central risk checks.
- Strategy logic should be deterministic and testable wherever practical.
- Every decision should be explainable and recorded.
- AI output must not directly authorize or submit trades.
- Execution must be reconciled with broker state.
- Live trading must remain disabled until the full safety and recovery process is validated.

## 3. Market data

The system is expected to consume MT5 market data initially. Data requirements include:
- Instrument/symbol identity.
- Bid and ask prices.
- Tick or candle timestamps.
- Timeframe.
- OHLCV or tick data as provided by the source.
- Data-source and freshness metadata.

Validate missing, stale, duplicated, out-of-order and abnormal data before analysis. Define timestamp conventions and market-session handling.

## 4. Analysis concepts

Potential analysis modules include:
- Swing highs and lows.
- Market structure.
- Break of Structure (BOS).
- Change of Character (CHoCH).
- Fair Value Gaps (FVG).
- Liquidity pools and sweeps.
- Order blocks.
- Support and resistance.
- Volatility and spread filters.
- Session and news context.

Each detector needs a written definition, configurable parameters, unit tests and chart examples. Avoid presenting subjective concepts as objectively certain; record the rules used by each detector.

## 5. Strategy interface

A strategy should declare:
- Unique strategy identifier and version.
- Supported instruments and timeframes.
- Required input data.
- Configuration parameters and defaults.
- Entry and exit rules.
- Signal expiry conditions.
- Stop-loss and take-profit proposal rules.
- Explanation metadata.
- Test coverage and validation status.

Strategy versions should be immutable after release. A changed strategy should receive a new version identifier.

## 6. Signal lifecycle

Proposed lifecycle:

```text
Market data
    |
Analysis
    |
Strategy evaluation
    |
Candidate signal
    |
Signal validation
    |
Central risk gateway
   / \
Reject Approve
  |      |
Record  Execution adapter
reason       |
          MT5/broker
              |
       Reconcile outcome
              |
        Persist and display
```

A signal should include a unique identifier, strategy/version, instrument, direction, proposed entry, stop-loss, take-profit, sizing inputs, timestamp, expiry and explanation.

## 7. Risk gateway

The risk gateway is mandatory. Potential checks include:
- Account trading enabled.
- Instrument permitted.
- Maximum risk per trade.
- Maximum open positions.
- Maximum aggregate exposure.
- Daily loss limit.
- Maximum drawdown.
- Spread and slippage constraints.
- Market/session restrictions.
- Minimum stop distance and valid order parameters.
- Margin availability.
- Duplicate signal/order prevention.

The exact policies and calculations must be specified and tested before use. Risk limits should be configurable only by authorized users and every change should be audited.

## 8. Position sizing

Position sizing must be calculated from account equity/balance, permitted risk, stop distance, instrument contract specifications, tick value, currency conversion and broker volume constraints.

Do not use a generic pip-value assumption across all symbols. Verify calculations against the broker's MT5 symbol metadata and test edge cases.

## 9. Execution and reconciliation

The execution adapter should:
- Validate the approved order request.
- Use an idempotent client order reference where possible.
- Submit to MT5.
- Capture request, response and broker identifiers.
- Handle rejection, timeout, partial fill and connection loss.
- Reconcile order and position state with MT5 before retrying uncertain submissions.

Never assume that a timeout means an order was not placed.

## 10. Chart explanations

The frontend is intended to show:
- Market structure and detected zones.
- Strategy entry/exit conditions.
- Proposed entry, stop-loss and take-profit.
- Risk approval or rejection and reason.
- Actual fills and position lifecycle.

The chart display must be derived from persisted, versioned analysis events where practical, so historical decisions can be reconstructed.

## 11. Backtesting and validation

Before a strategy can be enabled:
- Define exact rules and data assumptions.
- Use historical data with known provenance.
- Account for spread, commission, swap, slippage and execution constraints where relevant.
- Avoid look-ahead and survivorship bias.
- Separate development, validation and out-of-sample periods.
- Record strategy version and test configuration.
- Compare backtest assumptions with demo-forward results.

Backtest performance does not guarantee future results. Live deployment requires separate approval and monitoring.
