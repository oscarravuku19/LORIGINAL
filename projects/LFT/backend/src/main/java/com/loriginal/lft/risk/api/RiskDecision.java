package com.loriginal.lft.risk.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Outcome of the central risk gateway (shared contract). APPROVED only if every check passed.
 * An APPROVED decision authorizes nothing by itself: execution has its own, separate permission.
 *
 * @param volume       lots, rounded DOWN to the broker volume step (null when REJECTED before sizing)
 * @param riskAmount   money lost at the stop for {@code volume}, account currency (null when not calculated)
 * @param riskPercent  riskAmount / equity x 100
 * @param rewardRisk   (|TP - entry|) / (|entry - SL|) using the prices actually checked
 * @param parameters   the effective risk parameters used (audit)
 * @param entryPrice   executable entry the decision was made on (ask for BUY, bid for SELL); null when unknown
 * @param stopLoss     stop-loss that was validated; execution must send exactly this value
 * @param takeProfit   take-profit that was validated; execution must send exactly this value
 */
public record RiskDecision(
        Outcome outcome,
        String symbol,
        TradeIntent.Side side,
        BigDecimal volume,
        BigDecimal riskAmount,
        BigDecimal riskPercent,
        BigDecimal rewardRisk,
        String accountCurrency,
        List<RiskCheck> checks,
        List<String> reasons,
        Map<String, Object> parameters,
        Instant evaluatedAt,
        BigDecimal entryPrice,
        BigDecimal stopLoss,
        BigDecimal takeProfit
) {
    public enum Outcome { APPROVED, REJECTED }

    public RiskDecision {
        checks = List.copyOf(checks);
        reasons = List.copyOf(reasons);
        parameters = Collections.unmodifiableMap(new LinkedHashMap<>(parameters));
    }

    /** Decision without validated price levels (entryPrice, stopLoss, takeProfit null). */
    public RiskDecision(Outcome outcome, String symbol, TradeIntent.Side side, BigDecimal volume, BigDecimal riskAmount,
                        BigDecimal riskPercent, BigDecimal rewardRisk, String accountCurrency, List<RiskCheck> checks,
                        List<String> reasons, Map<String, Object> parameters, Instant evaluatedAt) {
        this(outcome, symbol, side, volume, riskAmount, riskPercent, rewardRisk, accountCurrency, checks, reasons, parameters,
                evaluatedAt, null, null, null);
    }

    public boolean approved() {
        return outcome == Outcome.APPROVED;
    }

    /** One rule with its outcome and the exact values it was decided on. */
    public record RiskCheck(String name, boolean passed, String detail) {
    }
}
