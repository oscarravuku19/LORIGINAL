package com.loriginal.lft.strategies.lifecycle;

import com.loriginal.lft.risk.api.TradeIntent;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Persisted trade candidate ({@code strategies.trade_candidates}). The full strategy decision is kept as JSON. */
public record TradeCandidate(
        UUID id,
        String strategyId,
        String strategyVersion,
        String strategyParametersJson,
        String symbol,
        String signalTimeframe,
        Instant signalBarOpenUtc,
        Instant signalBarCloseUtc,
        long signalBarRaw,
        TradeIntent.Side direction,
        BigDecimal entryReference,
        BigDecimal stopLoss,
        BigDecimal takeProfit,
        BigDecimal riskReward,
        String strategyDecisionJson,
        CandidateState state,
        Instant expiresAt,
        UUID scanRunId,
        Instant createdAt,
        Instant updatedAt
) {
    public TradeIntent toIntent() {
        return new TradeIntent(strategyId, strategyVersion, id.toString(), symbol, direction, entryReference, stopLoss,
                takeProfit, signalBarCloseUtc);
    }

    /** Deterministic MT5 client order id for this candidate (idempotency key), 24 chars. */
    public String clientOrderId() {
        return "lft-" + id.toString().replace("-", "").substring(0, 20);
    }
}
