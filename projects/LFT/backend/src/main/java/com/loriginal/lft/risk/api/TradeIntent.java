package com.loriginal.lft.risk.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * A proposed trade submitted to the risk gateway (shared contract). Built from a strategy CANDIDATE.
 *
 * @param side             BUY or SELL
 * @param entryReference   reference entry price (e.g. last completed bar close); the gateway also checks live bid/ask
 * @param candidateRef     lifecycle candidate id or backtest reference, for audit
 * @param signalBarCloseUtc close time of the completed bar that produced the signal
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
        Instant signalBarCloseUtc
) {
    public enum Side { BUY, SELL }

    public TradeIntent {
        Objects.requireNonNull(symbol, "symbol");
        Objects.requireNonNull(side, "side");
    }
}
