package com.loriginal.lft.risk;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Risk limits, bound from {@code lft.risk.*}.
 *
 * <p><b>The defaults are conservative DEMO-trading proposals. They are not derived from any backtest and are NOT
 * proven optimal or profitable.</b> Review them before relying on them.</p>
 *
 * <p>Percent values are plain percentages (0.25 = 0.25 %). "Equity" bases use the live account equity, the daily
 * loss limit uses the balance at the start of the UTC day.</p>
 *
 * @param riskPerTradePercent              money risked at the stop per trade, percent of equity
 * @param dailyLossLimitPercent            maximum loss for the UTC day, percent of day-start balance
 * @param maxOpenPositions                 maximum simultaneously open positions
 * @param maxAggregateOpenRiskPercent      maximum sum of open risk (to stop) including the new trade, percent of equity
 * @param maxPositionsPerInstrument        maximum open positions on one symbol
 * @param minRewardRisk                    minimum reward:risk computed from the live entry price
 * @param maxCurrencyOpenRiskPercent       maximum open risk attributed to one currency (both legs of a pair), percent of equity
 * @param maxFloatingDrawdownPercent       maximum (balance - equity) / balance, percent
 * @param maxPeakDrawdownPercent           maximum (peakEquity - equity) / peakEquity, percent (only when the peak is known)
 * @param maxSpreadFractionOfStop          maximum live spread as a fraction of the stop distance
 * @param maxEntryDeviationFractionOfStop  maximum |live entry - reference entry| as a fraction of the stop distance
 * @param blockedSessionsUtc               daily UTC windows {@code HH:mm-HH:mm} (start inclusive, end exclusive, may wrap midnight)
 * @param weekendBlockEnabled              block from Friday 21:00 UTC until Sunday 22:00 UTC
 * @param allowedAccountCurrencies         accepted account currencies; empty = any
 * @param requireDemoAccount               reject any account whose trade mode is not DEMO
 */
@ConfigurationProperties(prefix = "lft.risk")
public record RiskParameters(
        @DefaultValue("0.25") BigDecimal riskPerTradePercent,
        @DefaultValue("1.0") BigDecimal dailyLossLimitPercent,
        @DefaultValue("3") int maxOpenPositions,
        @DefaultValue("0.75") BigDecimal maxAggregateOpenRiskPercent,
        @DefaultValue("1") int maxPositionsPerInstrument,
        @DefaultValue("2.0") BigDecimal minRewardRisk,
        @DefaultValue("0.50") BigDecimal maxCurrencyOpenRiskPercent,
        @DefaultValue("2.0") BigDecimal maxFloatingDrawdownPercent,
        @DefaultValue("5.0") BigDecimal maxPeakDrawdownPercent,
        @DefaultValue("0.10") BigDecimal maxSpreadFractionOfStop,
        @DefaultValue("0.25") BigDecimal maxEntryDeviationFractionOfStop,
        @DefaultValue("21:00-23:00") List<String> blockedSessionsUtc,
        @DefaultValue("true") boolean weekendBlockEnabled,
        List<String> allowedAccountCurrencies,
        @DefaultValue("true") boolean requireDemoAccount
) {
    public RiskParameters {
        positive(riskPerTradePercent, "riskPerTradePercent");
        positive(dailyLossLimitPercent, "dailyLossLimitPercent");
        positive(maxAggregateOpenRiskPercent, "maxAggregateOpenRiskPercent");
        positive(minRewardRisk, "minRewardRisk");
        positive(maxCurrencyOpenRiskPercent, "maxCurrencyOpenRiskPercent");
        positive(maxFloatingDrawdownPercent, "maxFloatingDrawdownPercent");
        positive(maxPeakDrawdownPercent, "maxPeakDrawdownPercent");
        positive(maxSpreadFractionOfStop, "maxSpreadFractionOfStop");
        positive(maxEntryDeviationFractionOfStop, "maxEntryDeviationFractionOfStop");
        if (riskPerTradePercent.compareTo(BigDecimal.TEN) > 0) {
            throw new IllegalArgumentException("lft.risk.riskPerTradePercent must be <= 10");
        }
        if (maxOpenPositions < 1 || maxPositionsPerInstrument < 1) {
            throw new IllegalArgumentException("lft.risk: position limits must be >= 1");
        }
        blockedSessionsUtc = blockedSessionsUtc == null ? List.of() : List.copyOf(blockedSessionsUtc);
        for (String s : blockedSessionsUtc) {
            parseWindow(s);
        }
        allowedAccountCurrencies = allowedAccountCurrencies == null ? List.of()
                : allowedAccountCurrencies.stream().map(c -> c.trim().toUpperCase()).toList();
    }

    private static void positive(BigDecimal v, String name) {
        if (v == null || v.signum() <= 0) {
            throw new IllegalArgumentException("lft.risk." + name + " must be > 0");
        }
    }

    /** A parsed blocked window; {@code start > end} means it wraps past midnight. */
    public record Window(LocalTime start, LocalTime end) {
        public boolean contains(LocalTime t) {
            if (start.equals(end)) {
                return false;
            }
            return start.isBefore(end)
                    ? !t.isBefore(start) && t.isBefore(end)
                    : !t.isBefore(start) || t.isBefore(end);
        }
    }

    /** Parse {@code HH:mm-HH:mm}. */
    public static Window parseWindow(String text) {
        try {
            String[] p = text.trim().split("-");
            if (p.length != 2) {
                throw new IllegalArgumentException("expected HH:mm-HH:mm");
            }
            return new Window(LocalTime.parse(p[0].trim()), LocalTime.parse(p[1].trim()));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("lft.risk.blockedSessionsUtc invalid window '" + text + "': " + e.getMessage());
        }
    }

    public static RiskParameters defaults() {
        return new RiskParameters(new BigDecimal("0.25"), new BigDecimal("1.0"), 3, new BigDecimal("0.75"), 1,
                new BigDecimal("2.0"), new BigDecimal("0.50"), new BigDecimal("2.0"), new BigDecimal("5.0"),
                new BigDecimal("0.10"), new BigDecimal("0.25"), List.of("21:00-23:00"), true, List.of(), true);
    }

    /** The effective parameters for the decision audit trail. */
    public Map<String, Object> asMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("riskPerTradePercent", riskPerTradePercent);
        m.put("dailyLossLimitPercent", dailyLossLimitPercent);
        m.put("maxOpenPositions", maxOpenPositions);
        m.put("maxAggregateOpenRiskPercent", maxAggregateOpenRiskPercent);
        m.put("maxPositionsPerInstrument", maxPositionsPerInstrument);
        m.put("minRewardRisk", minRewardRisk);
        m.put("maxCurrencyOpenRiskPercent", maxCurrencyOpenRiskPercent);
        m.put("maxFloatingDrawdownPercent", maxFloatingDrawdownPercent);
        m.put("maxPeakDrawdownPercent", maxPeakDrawdownPercent);
        m.put("maxSpreadFractionOfStop", maxSpreadFractionOfStop);
        m.put("maxEntryDeviationFractionOfStop", maxEntryDeviationFractionOfStop);
        m.put("blockedSessionsUtc", blockedSessionsUtc);
        m.put("weekendBlockEnabled", weekendBlockEnabled);
        m.put("allowedAccountCurrencies", allowedAccountCurrencies);
        m.put("requireDemoAccount", requireDemoAccount);
        return m;
    }
}
