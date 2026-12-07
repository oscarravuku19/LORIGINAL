package com.loriginal.lft.backtest;

import com.loriginal.lft.backtest.BacktestReport.Metrics;
import com.loriginal.lft.backtest.BacktestReport.TradeRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.loriginal.lft.backtest.BacktestFixtures.bd;
import static org.assertj.core.api.Assertions.assertThat;

/** Statistics on SYNTHETIC trades (test fixtures, not performance). */
class MetricsCalculatorTest {

    private static final BigDecimal INITIAL = bd("10000");

    /** pnl, R = pnl / 50, symbol EURUSD, entry/exit given. */
    private static TradeRecord trade(int n, String symbol, String entry, String exit, String pnl) {
        BigDecimal p = bd(pnl);
        return new TradeRecord(n, symbol, "BUY", Instant.parse(entry), Instant.parse(entry), bd("1.1"), Instant.parse(exit), bd("1.1"),
                bd("1"), bd("1.09"), bd("1.12"), p.signum() > 0 ? "TP" : "SL", 1, p, BigDecimal.ZERO, p, bd("50"),
                p.divide(bd("50"), 4, java.math.RoundingMode.HALF_EVEN), MetricsCalculator.sessionOf(Instant.parse(entry)), null);
    }

    private static List<TradeRecord> sample() {
        // net P/L in order: +100 -50 -30 +200 -80 -20 -10 +60  (exit times ascending; entries spread over sessions/months)
        return List.of(
                trade(1, "EURUSD", "2025-01-06T06:59:00Z", "2025-01-06T08:00:00Z", "100"),
                trade(2, "EURUSD", "2025-01-07T07:00:00Z", "2025-01-07T09:00:00Z", "-50"),
                trade(3, "GBPUSD", "2025-01-08T11:59:00Z", "2025-01-08T13:00:00Z", "-30"),
                trade(4, "EURUSD", "2025-01-09T12:00:00Z", "2025-01-09T15:00:00Z", "200"),
                trade(5, "GBPUSD", "2025-02-03T16:00:00Z", "2025-02-03T18:00:00Z", "-80"),
                trade(6, "EURUSD", "2025-02-04T20:59:00Z", "2025-02-04T22:00:00Z", "-20"),
                trade(7, "GBPUSD", "2025-02-05T21:00:00Z", "2025-02-05T23:00:00Z", "-10"),
                trade(8, "EURUSD", "2025-02-06T23:59:00Z", "2025-02-07T01:00:00Z", "60"));
    }

    @Test
    void overallStatistics() {
        Metrics m = MetricsCalculator.compute(sample(), INITIAL);
        assertThat(m.trades()).isEqualTo(8);
        assertThat(m.wins()).isEqualTo(3);
        assertThat(m.losses()).isEqualTo(5);
        assertThat(m.breakeven()).isZero();
        assertThat(m.winRate()).isEqualByComparingTo("37.50");
        assertThat(m.grossProfit()).isEqualByComparingTo("360");
        assertThat(m.grossLoss()).isEqualByComparingTo("-190");
        assertThat(m.profitFactor()).isEqualByComparingTo("1.8947");                // 360 / 190
        assertThat(m.netProfit()).isEqualByComparingTo("170");
        assertThat(m.netReturnPercent()).isEqualByComparingTo("1.7");
        assertThat(m.endingBalance()).isEqualByComparingTo("10170");
        assertThat(m.averageWin()).isEqualByComparingTo("120");
        assertThat(m.averageLoss()).isEqualByComparingTo("-38");
        assertThat(m.payoffRatio()).isEqualByComparingTo("3.1579");
        assertThat(m.averageR()).isEqualByComparingTo("0.425");                      // 170 / 50 / 8
        assertThat(m.averageWinR()).isEqualByComparingTo("2.4");
        assertThat(m.averageLossR()).isEqualByComparingTo("-0.76");
        assertThat(m.averageAchievedRR()).isEqualByComparingTo("3.1579");
        assertThat(m.maxConsecutiveLosses()).isEqualTo(3);                           // -80 -20 -10
        assertThat(m.insufficientSample()).isTrue();
    }

    @Test
    void drawdownOnTheClosedTradeEquityCurve() {
        // equity: 10100 10050 10020 10220(peak) 10140 10120 10110 10170 -> max drawdown 10220 - 10110
        Metrics m = MetricsCalculator.compute(sample(), INITIAL);
        assertThat(m.maxDrawdown()).isEqualByComparingTo("110");
        assertThat(m.maxDrawdownPercent()).isEqualByComparingTo("1.0763");           // 110 / 10220
    }

    @Test
    void drawdownIgnoresInputOrderAndUsesExitTime() {
        List<TradeRecord> shuffled = new ArrayList<>(sample());
        java.util.Collections.reverse(shuffled);
        assertThat(MetricsCalculator.compute(shuffled, INITIAL).maxDrawdown()).isEqualByComparingTo("110");
    }

    @Test
    void noLosingTradeMeansNoProfitFactor_andBreakevenResetsTheLosingStreak() {
        List<TradeRecord> only = List.of(trade(1, "EURUSD", "2025-01-06T01:00:00Z", "2025-01-06T02:00:00Z", "10"));
        Metrics m = MetricsCalculator.compute(only, INITIAL);
        assertThat(m.profitFactor()).isNull();
        assertThat(m.averageLoss()).isNull();
        assertThat(m.maxDrawdown()).isEqualByComparingTo("0");

        List<TradeRecord> streak = List.of(
                trade(1, "EURUSD", "2025-01-06T01:00:00Z", "2025-01-06T02:00:00Z", "-10"),
                trade(2, "EURUSD", "2025-01-06T03:00:00Z", "2025-01-06T04:00:00Z", "-10"),
                trade(3, "EURUSD", "2025-01-06T05:00:00Z", "2025-01-06T06:00:00Z", "0"),
                trade(4, "EURUSD", "2025-01-06T07:00:00Z", "2025-01-06T08:00:00Z", "-10"));
        Metrics s = MetricsCalculator.compute(streak, INITIAL);
        assertThat(s.maxConsecutiveLosses()).isEqualTo(2);
        assertThat(s.breakeven()).isEqualTo(1);
        assertThat(s.wins()).isZero();
    }

    @Test
    void emptyTradeListIsAllZeroAndInsufficient() {
        Metrics m = MetricsCalculator.compute(List.of(), INITIAL);
        assertThat(m.trades()).isZero();
        assertThat(m.winRate()).isNull();
        assertThat(m.profitFactor()).isNull();
        assertThat(m.netProfit()).isEqualByComparingTo("0");
        assertThat(m.endingBalance()).isEqualByComparingTo("10000");
        assertThat(m.insufficientSample()).isTrue();
    }

    @Test
    void sampleSizeFlagSwitchesAtThirtyTrades() {
        List<TradeRecord> t29 = new ArrayList<>();
        for (int i = 0; i < 29; i++) t29.add(trade(i + 1, "EURUSD", "2025-01-06T01:00:00Z", "2025-01-06T02:00:00Z", "1"));
        assertThat(MetricsCalculator.compute(t29, INITIAL).insufficientSample()).isTrue();
        t29.add(trade(30, "EURUSD", "2025-01-06T01:00:00Z", "2025-01-06T02:00:00Z", "1"));
        assertThat(MetricsCalculator.compute(t29, INITIAL).insufficientSample()).isFalse();
    }

    @Test
    void sessionBucketsByUtcHour() {
        assertThat(MetricsCalculator.sessionOf(Instant.parse("2025-01-06T00:00:00Z"))).isEqualTo("ASIA");
        assertThat(MetricsCalculator.sessionOf(Instant.parse("2025-01-06T06:59:59Z"))).isEqualTo("ASIA");
        assertThat(MetricsCalculator.sessionOf(Instant.parse("2025-01-06T07:00:00Z"))).isEqualTo("LONDON");
        assertThat(MetricsCalculator.sessionOf(Instant.parse("2025-01-06T11:59:59Z"))).isEqualTo("LONDON");
        assertThat(MetricsCalculator.sessionOf(Instant.parse("2025-01-06T12:00:00Z"))).isEqualTo("LONDON_NY");
        assertThat(MetricsCalculator.sessionOf(Instant.parse("2025-01-06T15:59:59Z"))).isEqualTo("LONDON_NY");
        assertThat(MetricsCalculator.sessionOf(Instant.parse("2025-01-06T16:00:00Z"))).isEqualTo("NEW_YORK");
        assertThat(MetricsCalculator.sessionOf(Instant.parse("2025-01-06T20:59:59Z"))).isEqualTo("NEW_YORK");
        assertThat(MetricsCalculator.sessionOf(Instant.parse("2025-01-06T21:00:00Z"))).isEqualTo("ROLLOVER");
        assertThat(MetricsCalculator.sessionOf(Instant.parse("2025-01-06T23:59:59Z"))).isEqualTo("ROLLOVER");
    }

    @Test
    void groupingBySessionInstrumentAndMonth() {
        Map<String, Metrics> session = MetricsCalculator.groupBy(sample(), INITIAL, TradeRecord::session);
        assertThat(session.keySet()).containsExactly("ASIA", "LONDON", "LONDON_NY", "NEW_YORK", "ROLLOVER");
        assertThat(session.get("ASIA").trades()).isEqualTo(1);                       // 06:59 entry
        assertThat(session.get("LONDON").trades()).isEqualTo(2);                     // 07:00 and 11:59
        assertThat(session.get("LONDON_NY").trades()).isEqualTo(1);                  // 12:00
        assertThat(session.get("NEW_YORK").trades()).isEqualTo(2);                   // 16:00 and 20:59
        assertThat(session.get("ROLLOVER").trades()).isEqualTo(2);                   // 21:00 and 23:59
        assertThat(session.get("LONDON").netProfit()).isEqualByComparingTo("-80");   // -50 and -30

        Map<String, Metrics> symbol = MetricsCalculator.groupBy(sample(), INITIAL, TradeRecord::symbol);
        assertThat(symbol.get("EURUSD").trades()).isEqualTo(5);
        assertThat(symbol.get("EURUSD").netProfit()).isEqualByComparingTo("290");    // 100 -50 +200 -20 +60
        assertThat(symbol.get("GBPUSD").netProfit()).isEqualByComparingTo("-120");   // -30 -80 -10

        Map<String, Metrics> month = MetricsCalculator.groupBy(sample(), INITIAL, t -> MetricsCalculator.monthOf(t.exitTimeUtc()));
        assertThat(month.keySet()).containsExactly("2025-01", "2025-02");
        assertThat(month.get("2025-01").netProfit()).isEqualByComparingTo("220");    // 100 -50 -30 +200
        assertThat(month.get("2025-02").netProfit()).isEqualByComparingTo("-50");    // -80 -20 -10 +60
        // the last trade exits on 2025-02-07 01:00, still February; a trade exiting after midnight UTC belongs to the next month
        assertThat(MetricsCalculator.monthOf(Instant.parse("2025-01-31T23:59:59Z"))).isEqualTo("2025-01");
        assertThat(MetricsCalculator.monthOf(Instant.parse("2025-02-01T00:00:00Z"))).isEqualTo("2025-02");
    }
}
