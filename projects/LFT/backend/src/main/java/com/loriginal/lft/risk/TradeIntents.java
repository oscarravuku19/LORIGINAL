package com.loriginal.lft.risk;

import com.loriginal.lft.risk.api.TradeIntent;
import com.loriginal.lft.strategies.engine.StrategyDecision;

import java.math.BigDecimal;
import java.util.Map;

/** Adapter from a strategy CANDIDATE to a {@link TradeIntent}. */
public final class TradeIntents {

    /** Indicator key under which a strategy publishes its reward:risk multiple. */
    public static final String REWARD_RISK_TARGET_KEY = "risk.reward_risk_target";
    /** Indicator key under which a strategy publishes its widest acceptable stop distance (price units). */
    public static final String MAX_STOP_DISTANCE_KEY = "risk.max_stop_distance";

    private TradeIntents() {
    }

    /**
     * @throws IllegalArgumentException unless the decision is a CANDIDATE with BUY/SELL direction, entry/SL/TP and the
     *                                  signal-timeframe candle close time
     */
    public static TradeIntent fromCandidate(StrategyDecision d, String candidateRef) {
        if (d == null) {
            throw new IllegalArgumentException("decision is required");
        }
        if (candidateRef == null || candidateRef.isBlank()) {
            throw new IllegalArgumentException("candidateRef is required");
        }
        if (d.status() != StrategyDecision.Status.CANDIDATE) {
            throw new IllegalArgumentException("Only CANDIDATE decisions can become trade intents (was " + d.status() + ")");
        }
        TradeIntent.Side side = switch (d.direction() == null ? StrategyDecision.Direction.NONE : d.direction()) {
            case BUY -> TradeIntent.Side.BUY;
            case SELL -> TradeIntent.Side.SELL;
            case NONE -> throw new IllegalArgumentException("Candidate has no BUY/SELL direction");
        };
        if (d.entryReference() == null || d.stopLoss() == null || d.takeProfit() == null) {
            throw new IllegalArgumentException("Candidate is missing entryReference, stopLoss or takeProfit");
        }
        StrategyDecision.CandleRef signal = d.signalTimeframe() == null ? null : d.candles().get(d.signalTimeframe());
        if (signal == null || signal.closeTimeUtc() == null) {
            throw new IllegalArgumentException("Candidate has no " + d.signalTimeframe() + " candle close time");
        }
        Map<String, BigDecimal> ind = d.indicators() == null ? Map.of() : d.indicators();
        return new TradeIntent(d.strategyId(), d.strategyVersion(), candidateRef, d.symbol(), side,
                d.entryReference(), d.stopLoss(), d.takeProfit(), signal.closeTimeUtc(),
                ind.get(REWARD_RISK_TARGET_KEY), ind.get(MAX_STOP_DISTANCE_KEY));
    }
}
