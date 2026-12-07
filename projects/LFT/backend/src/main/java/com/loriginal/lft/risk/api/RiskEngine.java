package com.loriginal.lft.risk.api;

/**
 * Pure, deterministic risk evaluation (shared contract). No I/O, no clock reads: everything comes from
 * the {@link RiskContext}. Used identically by the live gateway and by the backtester.
 */
public interface RiskEngine {

    RiskDecision evaluate(TradeIntent intent, RiskContext context);
}
