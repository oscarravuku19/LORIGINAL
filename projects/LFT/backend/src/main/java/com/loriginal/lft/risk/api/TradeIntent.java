package com.loriginal.lft.risk.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * A proposed trade submitted to the risk gateway (shared contract). Built from a strategy CANDIDATE.
 *
 * <p>The strategy's {@code takeProfit} is a reference computed from {@code entryReference}. Before risk evaluation
 * the gateway (and the backtester) pass the intent through {@code TradeIntentPreparer}, which recomputes the
 * take-profit from the executable entry (ask for BUY, bid for SELL) and the structural stop. The prepared intent
 * is what the risk engine validates and what execution may send; it is never changed after approval.</p>
 *
 * @param side             BUY or SELL
 * @param entryReference   reference entry price (e.g. last completed bar close); the gateway also checks live bid/ask
 * @param candidateRef     lifecycle candidate id or backtest reference, for audit
 * @param signalBarCloseUtc close time of the completed bar that produced the signal
 * @param rewardRiskTarget the strategy's reward:risk multiple; null = use the risk engine minimum
 * @param maxStopDistance  widest stop distance (price units) the strategy accepts, re-checked against the live entry;
 *                         null = not supplied (the preparer then rejects: it cannot re-validate the stop)
 */
public record TradeIntent(
        String strategyId,
        String strategyVersion,
        String candidateRef,
        String symbol,
        Side side,
        BigDecimal entryReference,
        BigDecimal stopLoss,
        BigDecimal takeProfit,
        Instant signalBarCloseUtc,
        BigDecimal rewardRiskTarget,
        BigDecimal maxStopDistance
) {
    public enum Side { BUY, SELL }

    public TradeIntent {
        Objects.requireNonNull(symbol, "symbol");
        Objects.requireNonNull(side, "side");
    }

    /** Intent without strategy preparation hints (rewardRiskTarget and maxStopDistance null). */
    public TradeIntent(String strategyId, String strategyVersion, String candidateRef, String symbol, Side side,
                       BigDecimal entryReference, BigDecimal stopLoss, BigDecimal takeProfit, Instant signalBarCloseUtc) {
        this(strategyId, strategyVersion, candidateRef, symbol, side, entryReference, stopLoss, takeProfit, signalBarCloseUtc,
                null, null);
    }

    /** Copy with new protective levels (used only by the preparer, before risk evaluation). */
    public TradeIntent withLevels(BigDecimal newStopLoss, BigDecimal newTakeProfit) {
        return new TradeIntent(strategyId, strategyVersion, candidateRef, symbol, side, entryReference, newStopLoss, newTakeProfit,
                signalBarCloseUtc, rewardRiskTarget, maxStopDistance);
    }

    /** Copy with strategy preparation hints. */
    public TradeIntent withHints(BigDecimal newRewardRiskTarget, BigDecimal newMaxStopDistance) {
        return new TradeIntent(strategyId, strategyVersion, candidateRef, symbol, side, entryReference, stopLoss, takeProfit,
                signalBarCloseUtc, newRewardRiskTarget, newMaxStopDistance);
    }
}
