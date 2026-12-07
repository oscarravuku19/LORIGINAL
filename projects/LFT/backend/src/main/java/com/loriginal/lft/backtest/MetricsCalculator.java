package com.loriginal.lft.backtest;

import com.loriginal.lft.backtest.BacktestReport.Metrics;
import com.loriginal.lft.backtest.BacktestReport.TradeRecord;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/** Pure statistics over a list of closed trades. No I/O, no clock. */
public final class MetricsCalculator {

    public static final int MIN_SAMPLE = 30;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM").withZone(ZoneOffset.UTC);

    private MetricsCalculator() {
    }

    /** UTC session of an instant: ASIA 00-07, LONDON 07-12, LONDON_NY 12-16, NEW_YORK 16-21, ROLLOVER 21-24. */
    public static String sessionOf(Instant t) {
        int h = t.atZone(ZoneOffset.UTC).getHour();
        if (h < 7) return "ASIA";
        if (h < 12) return "LONDON";
        if (h < 16) return "LONDON_NY";
        if (h < 21) return "NEW_YORK";
        return "ROLLOVER";
    }

    public static String monthOf(Instant t) {
        return MONTH.format(t);
    }

    /** Statistics of {@code trades}; drawdown runs on the closed-trade equity curve starting at {@code initialBalance}. */
    public static Metrics compute(List<TradeRecord> trades, BigDecimal initialBalance) {
        List<TradeRecord> sorted = trades.stream()
                .sorted(Comparator.comparing(TradeRecord::exitTimeUtc).thenComparingInt(TradeRecord::number)).toList();
        int n = sorted.size();
        int wins = 0, losses = 0, breakeven = 0, streak = 0, maxStreak = 0;
        BigDecimal grossProfit = BigDecimal.ZERO, grossLoss = BigDecimal.ZERO, sumR = BigDecimal.ZERO;
        BigDecimal sumWinR = BigDecimal.ZERO, sumLossR = BigDecimal.ZERO;
        BigDecimal equity = initialBalance, peak = initialBalance, maxDd = BigDecimal.ZERO, maxDdPct = BigDecimal.ZERO;

        for (TradeRecord t : sorted) {
            BigDecimal pnl = t.netPnl();
            BigDecimal r = t.rMultiple() == null ? BigDecimal.ZERO : t.rMultiple();
            sumR = sumR.add(r);
            if (pnl.signum() > 0) {
                wins++;
                grossProfit = grossProfit.add(pnl);
                sumWinR = sumWinR.add(r);
                streak = 0;
            } else if (pnl.signum() < 0) {
                losses++;
                grossLoss = grossLoss.add(pnl);
                sumLossR = sumLossR.add(r);
                streak++;
                maxStreak = Math.max(maxStreak, streak);
            } else {
                breakeven++;
                streak = 0;
            }
            equity = equity.add(pnl);
            if (equity.compareTo(peak) > 0) peak = equity;
            BigDecimal dd = peak.subtract(equity);
            if (dd.compareTo(maxDd) > 0) maxDd = dd;
            if (peak.signum() > 0) {
                BigDecimal pct = dd.multiply(HUNDRED).divide(peak, 4, RoundingMode.HALF_EVEN);
                if (pct.compareTo(maxDdPct) > 0) maxDdPct = pct;
            }
        }
        BigDecimal net = grossProfit.add(grossLoss);
        BigDecimal avgWin = wins == 0 ? null : div(grossProfit, wins, 2);
        BigDecimal avgLoss = losses == 0 ? null : div(grossLoss, losses, 2);
        BigDecimal avgWinR = wins == 0 ? null : div(sumWinR, wins, 4);
        BigDecimal avgLossR = losses == 0 ? null : div(sumLossR, losses, 4);
        return new Metrics(
                n, wins, losses, breakeven,
                n == 0 ? null : BigDecimal.valueOf(wins).multiply(HUNDRED).divide(BigDecimal.valueOf(n), 2, RoundingMode.HALF_EVEN),
                grossProfit.setScale(2, RoundingMode.HALF_EVEN),
                grossLoss.setScale(2, RoundingMode.HALF_EVEN),
                grossLoss.signum() == 0 ? null : grossProfit.divide(grossLoss.abs(), 4, RoundingMode.HALF_EVEN),
                net.setScale(2, RoundingMode.HALF_EVEN),
                net.multiply(HUNDRED).divide(initialBalance, 4, RoundingMode.HALF_EVEN),
                initialBalance.add(net).setScale(2, RoundingMode.HALF_EVEN),
                avgWin,
                avgLoss,
                avgWin == null || avgLoss == null ? null : avgWin.divide(avgLoss.abs(), 4, RoundingMode.HALF_EVEN),
                n == 0 ? null : div(sumR, n, 4),
                avgWinR,
                avgLossR,
                avgWinR == null || avgLossR == null || avgLossR.signum() == 0 ? null
                        : avgWinR.divide(avgLossR.abs(), 4, RoundingMode.HALF_EVEN),
                maxStreak,
                maxDd.setScale(2, RoundingMode.HALF_EVEN),
                maxDdPct.setScale(4, RoundingMode.HALF_EVEN),
                null, null,
                n < MIN_SAMPLE);
    }

    /** Group trades by {@code key} (sorted by key) and compute each group in isolation. */
    public static Map<String, Metrics> groupBy(List<TradeRecord> trades, BigDecimal initialBalance, Function<TradeRecord, String> key) {
        Map<String, List<TradeRecord>> groups = new TreeMap<>();
        for (TradeRecord t : trades) {
            groups.computeIfAbsent(key.apply(t), k -> new ArrayList<>()).add(t);
        }
        Map<String, Metrics> out = new LinkedHashMap<>();
        groups.forEach((k, v) -> out.put(k, compute(v, initialBalance)));
        return out;
    }

    private static BigDecimal div(BigDecimal sum, int count, int scale) {
        return sum.divide(BigDecimal.valueOf(count), scale, RoundingMode.HALF_EVEN);
    }
}
