package com.loriginal.lft.backtest;

import com.loriginal.lft.backtest.BacktestFixtures.ScriptedStrategy;
import com.loriginal.lft.backtest.BacktestFixtures.StubRisk;
import com.loriginal.lft.backtest.BacktestReport.RejectedCandidate;
import com.loriginal.lft.backtest.BacktestReport.TradeRecord;
import com.loriginal.lft.strategies.data.IndicatorProvider;
import com.loriginal.lft.strategies.engine.Bar;
import com.loriginal.lft.strategies.engine.IndicatorSpec;
import com.loriginal.lft.strategies.engine.StrategyDecision.Direction;
import com.loriginal.lft.strategies.engine.TimeframeRequirement;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static com.loriginal.lft.backtest.BacktestFixtures.BASE;
import static com.loriginal.lft.backtest.BacktestFixtures.EURUSD;
import static com.loriginal.lft.backtest.BacktestFixtures.bd;
import static com.loriginal.lft.backtest.BacktestFixtures.candidate;
import static com.loriginal.lft.backtest.BacktestFixtures.close;
import static com.loriginal.lft.backtest.BacktestFixtures.h1Bars;
import static com.loriginal.lft.backtest.BacktestFixtures.params;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Simulator arithmetic on SYNTHETIC bars (test fixtures, not market data, not performance). */
class BacktestEngineTest {

    private static final IndicatorProvider NO_INDICATORS = (symbol, tf, bars, spec) -> Map.of();

    private static BacktestReport run(ScriptedStrategy strategy, StubRisk risk, List<Bar> bars, BacktestParams p) {
        return run(strategy, risk, Map.of("H1", bars), p);
    }

    private static BacktestReport run(ScriptedStrategy strategy, StubRisk risk, Map<String, List<Bar>> byTimeframe, BacktestParams p) {
        HistoricalBarSource source = (symbol, tf, from, to) -> BacktestFixtures.series(symbol, tf, byTimeframe.get(tf), 10);
        return new BacktestEngine(source, NO_INDICATORS, risk).run("test-run", Instant.parse("2030-01-01T00:00:00Z"), p, strategy,
                Map.of("EURUSD", EURUSD), "TEST FIXTURE");
    }

    private static BacktestReport buyScenario(String bar2, String bar3, BacktestParams p, StubRisk risk) {
        List<Bar> bars = h1Bars(
                "1.1000 1.1005 1.0995 1.1000",   // 0 signal bar
                "1.1002 1.1020 1.0990 1.1010",   // 1 entry bar
                bar2,
                bar3,
                "1.1000 1.1005 1.0995 1.1000");
        ScriptedStrategy strategy = ScriptedStrategy.h1Only(1).at(close(0), candidate(Direction.BUY, close(0), "1.1000", "1.0950", "1.1100"));
        return run(strategy, risk, bars, p);
    }

    private static BacktestParams p(int bars) {
        return BacktestFixtures.barSpreadParams(bars);
    }

    @Test
    void entersAtNextBarOpenPlusSpreadAndSlippage_andTakeProfitFillsExactly() {
        StubRisk risk = new StubRisk();
        BacktestReport r = buyScenario("1.1010 1.1105 1.1000 1.1100", "1.1100 1.1100 1.1100 1.1100", p(5), risk);

        assertThat(r.trades()).hasSize(1);
        TradeRecord t = r.trades().getFirst();
        assertThat(t.side()).isEqualTo("BUY");
        assertThat(t.signalBarCloseUtc()).isEqualTo(close(0));
        assertThat(t.entryTimeUtc()).isEqualTo(BASE.plusSeconds(3600));            // open of the NEXT bar
        // open 1.1002 + spread 10 pts (0.0001) + slippage 1 pt (0.00001)
        assertThat(t.entryPrice()).isEqualByComparingTo("1.10031");
        assertThat(t.exitReason()).isEqualTo("TP");
        assertThat(t.exitPrice()).isEqualByComparingTo("1.1100");
        assertThat(t.exitTimeUtc()).isEqualTo(close(2));
        // (1.1100 - 1.10031) / 0.00001 = 969 ticks x 1.0 per tick x 1 lot
        assertThat(t.grossPnl()).isEqualByComparingTo("969.00");
        assertThat(t.netPnl()).isEqualByComparingTo("969.00");
        assertThat(t.plannedRisk()).isEqualByComparingTo("500");
        assertThat(t.rMultiple()).isEqualByComparingTo("1.938");
        assertThat(t.session()).isEqualTo("ASIA");
        assertThat(t.risk().outcome()).isEqualTo("APPROVED");
        assertThat(t.risk().volume()).isEqualByComparingTo("1");

        // the risk engine saw the first executable quote, not a future quote at signal time
        assertThat(risk.contexts).hasSize(1);
        var ctx = risk.contexts.getFirst();
        assertThat(ctx.now()).isEqualTo(BASE.plusSeconds(3600));
        assertThat(ctx.specs().get("EURUSD").bid()).isEqualByComparingTo("1.1002");
        assertThat(ctx.specs().get("EURUSD").ask()).isEqualByComparingTo("1.1003");
        assertThat(ctx.account().equity()).isEqualByComparingTo("10000");
        assertThat(ctx.killSwitchEngaged()).isFalse();
        assertThat(ctx.openPositions()).isEmpty();
        assertThat(risk.intents.getFirst().stopLoss()).isEqualByComparingTo("1.0950");

        assertThat(r.resultType()).isEqualTo("BACKTEST");
        assertThat(r.disclaimer()).contains("not proof of profitability");
        assertThat(r.insufficientSample()).isTrue();
        assertThat(r.counts().tradesExecuted()).isEqualTo(1);
        assertThat(r.summary().endingBalance()).isEqualByComparingTo("10969.00");
    }


    @Test
    void delayedFirstTickDefersRiskChecksAndEntryUntilTheQuoteExists() {
        List<Bar> bars = h1Bars(
                "1.1000 1.1005 1.0995 1.1000",
                "1.1002 1.1020 1.0990 1.1010",
                "1.1010 1.1020 1.1000 1.1015",
                "1.1015 1.1020 1.1010 1.1015");
        Instant firstQuote = BASE.plusSeconds(3600).plusSeconds(17).plusMillis(237);
        HistoricalSeries base = BacktestFixtures.series("EURUSD", "H1", bars, 10);
        List<Instant> times = new java.util.ArrayList<>(java.util.Collections.nCopies(bars.size(), null));
        List<Integer> spreads = new java.util.ArrayList<>(java.util.Collections.nCopies(bars.size(), null));
        times.set(1, firstQuote);
        spreads.set(1, 9);
        HistoricalSeries withTicks = new HistoricalSeries("EURUSD", "H1", base.bars(), base.spreadPoints(),
                times, spreads, base.droppedNotClosed(), base.pages());
        HistoricalBarSource source = (symbol, tf, from, to) -> withTicks;
        StubRisk risk = new StubRisk();
        ScriptedStrategy strategy = ScriptedStrategy.h1Only(1)
                .at(close(0), candidate(Direction.BUY, close(0), "1.1000", "1.0950", "1.1100"));

        BacktestReport report = new BacktestEngine(source, NO_INDICATORS, risk).run("delayed-quote",
                Instant.parse("2030-01-01T00:00:00Z"), p(4), strategy, Map.of("EURUSD", EURUSD), "BROKER");

        assertThat(risk.contexts).hasSize(1);
        assertThat(risk.contexts.getFirst().now()).isEqualTo(firstQuote);
        assertThat(risk.contexts.getFirst().specs().get("EURUSD").ask()).isEqualByComparingTo("1.10029");
        assertThat(report.trades()).hasSize(1);
        assertThat(report.trades().getFirst().entryTimeUtc()).isEqualTo(firstQuote);
        assertThat(report.trades().getFirst().entryPrice()).isEqualByComparingTo("1.10030");
    }

    @Test
    void barSpreadModeRejectsMissingFirstTickInsteadOfUsingTheLaterBarSpread() {
        List<Bar> bars = h1Bars(
                "1.1000 1.1005 1.0995 1.1000",
                "1.1002 1.1020 1.0990 1.1010",
                "1.1010 1.1020 1.1000 1.1015");
        HistoricalBarSource source = (symbol, tf, from, to) ->
                new HistoricalSeries(symbol, tf, bars, bars.stream().map(b -> 10).toList(), 0, 1);
        StubRisk risk = new StubRisk();
        ScriptedStrategy strategy = ScriptedStrategy.h1Only(1)
                .at(close(0), candidate(Direction.BUY, close(0), "1.1000", "1.0950", "1.1100"));

        BacktestReport report = new BacktestEngine(source, NO_INDICATORS, risk).run("missing-first-tick",
                Instant.parse("2030-01-01T00:00:00Z"), p(3), strategy, Map.of("EURUSD", EURUSD), "BROKER");

        assertThat(risk.contexts).isEmpty();
        assertThat(report.trades()).isEmpty();
        assertThat(report.rejectedCandidates()).anyMatch(r -> r.stage().equals("SPREAD_DATA"));
    }

    @Test
    void stopLossFillsAtStopMinusSlippage() {
        BacktestReport r = buyScenario("1.1010 1.1020 1.0949 1.0960", "1.0960 1.0960 1.0960 1.0960", p(5), new StubRisk());
        TradeRecord t = r.trades().getFirst();
        assertThat(t.exitReason()).isEqualTo("SL");
        assertThat(t.exitPrice()).isEqualByComparingTo("1.09499");                  // 1.0950 - 1 point
        assertThat(t.netPnl()).isEqualByComparingTo("-532.00");                     // (1.09499 - 1.10031) / 0.00001
        assertThat(t.rMultiple()).isEqualByComparingTo("-1.064");
    }

    @Test
    void stopAndTargetInOneBarTakesTheStop() {
        BacktestReport r = buyScenario("1.1010 1.1105 1.0940 1.1000", "1.1000 1.1000 1.1000 1.1000", p(5), new StubRisk());
        TradeRecord t = r.trades().getFirst();
        assertThat(t.exitReason()).isEqualTo("SL");
        assertThat(t.netPnl()).isEqualByComparingTo("-532.00");
    }

    @Test
    void gapThroughStopFillsAtTheBarOpen() {
        BacktestReport r = buyScenario("1.0900 1.0920 1.0890 1.0910", "1.0910 1.0910 1.0910 1.0910", p(5), new StubRisk());
        TradeRecord t = r.trades().getFirst();
        assertThat(t.exitReason()).isEqualTo("SL_GAP");
        assertThat(t.exitPrice()).isEqualByComparingTo("1.0900");
        assertThat(t.exitTimeUtc()).isEqualTo(BASE.plusSeconds(3600L * 2));         // bar open, not close
        assertThat(t.netPnl()).isEqualByComparingTo("-1031.00");
    }

    @Test
    void gapThroughTargetFillsAtTheBarOpen() {
        BacktestReport r = buyScenario("1.1120 1.1130 1.1110 1.1125", "1.1125 1.1125 1.1125 1.1125", p(5), new StubRisk());
        TradeRecord t = r.trades().getFirst();
        assertThat(t.exitReason()).isEqualTo("TP_GAP");
        assertThat(t.exitPrice()).isEqualByComparingTo("1.1120");
    }

    @Test
    void sellEntersAtBidAndExitsOnTheAskSide() {
        List<Bar> bars = h1Bars(
                "1.1000 1.1005 1.0995 1.1000",
                "1.1002 1.1010 1.0990 1.1000",   // entry bar: SELL at bid 1.1002 - 1 pt
                "1.1000 1.1045 1.0990 1.1040",   // bid high 1.1045 -> ask 1.1046 < SL 1.1050: no exit
                "1.1040 1.10495 1.1030 1.1045",  // bid high 1.10495 -> ask 1.10505 >= SL: stopped (a bid-only simulator would miss it)
                "1.1000 1.1000 1.1000 1.1000");
        ScriptedStrategy strategy = ScriptedStrategy.h1Only(1).at(close(0), candidate(Direction.SELL, close(0), "1.1000", "1.1050", "1.0900"));
        BacktestReport r = run(strategy, new StubRisk(), bars, p(5));

        TradeRecord t = r.trades().getFirst();
        assertThat(t.side()).isEqualTo("SELL");
        assertThat(t.entryPrice()).isEqualByComparingTo("1.10019");
        assertThat(t.exitReason()).isEqualTo("SL");
        assertThat(t.exitTimeUtc()).isEqualTo(close(3));
        assertThat(t.exitPrice()).isEqualByComparingTo("1.10501");                  // SL + 1 point
        assertThat(t.netPnl()).isEqualByComparingTo("-482.00");                     // (1.10019 - 1.10501) / 0.00001
    }

    @Test
    void sellTakeProfitIsReachedThroughTheAsk() {
        List<Bar> bars = h1Bars(
                "1.1000 1.1005 1.0995 1.1000",
                "1.1002 1.1010 1.0990 1.1000",
                "1.1000 1.1010 1.0895 1.0900",   // bid low 1.0895 -> ask 1.0896 <= TP 1.0900
                "1.0900 1.0900 1.0900 1.0900",
                "1.0900 1.0900 1.0900 1.0900");
        ScriptedStrategy strategy = ScriptedStrategy.h1Only(1).at(close(0), candidate(Direction.SELL, close(0), "1.1000", "1.1050", "1.0900"));
        TradeRecord t = run(strategy, new StubRisk(), bars, p(5)).trades().getFirst();
        assertThat(t.exitReason()).isEqualTo("TP");
        assertThat(t.netPnl()).isEqualByComparingTo("1019.00");                     // (1.10019 - 1.0900) / 0.00001
    }

    @Test
    void sellTakeProfitRequiresTheAskToReachIt() {
        List<Bar> bars = h1Bars(
                "1.1000 1.1005 1.0995 1.1000",
                "1.1002 1.1010 1.0990 1.1000",
                "1.1000 1.1010 1.0895 1.0900",
                "1.0900 1.0900 1.0900 1.0900");
        ScriptedStrategy strategy = ScriptedStrategy.h1Only(1).at(close(0), candidate(Direction.SELL, close(0), "1.1000", "1.1050", "1.0896"));
        // bid low 1.0895 <= TP 1.0896 but ask low 1.0896 -> exactly equal: reached. Move the target 1 point lower to prove the ask rule.
        ScriptedStrategy strict = ScriptedStrategy.h1Only(1).at(close(0), candidate(Direction.SELL, close(0), "1.1000", "1.1050", "1.08959"));
        assertThat(run(strategy, new StubRisk(), bars, p(4)).trades().getFirst().exitReason()).isEqualTo("TP");
        TradeRecord t = run(strict, new StubRisk(), bars, p(4)).trades().getFirst();
        assertThat(t.exitReason()).isEqualTo("END_OF_DATA");
    }

    @Test
    void fixedSpreadAndCommissionArithmetic() {
        BacktestParams params = params(BASE, BASE.plusSeconds(3600L * 5), SpreadMode.FIXED, 20, "0", "3.5", null);
        BacktestReport r = buyScenario("1.1010 1.1105 1.1000 1.1100", "1.1100 1.1100 1.1100 1.1100", params, new StubRisk());
        TradeRecord t = r.trades().getFirst();
        assertThat(t.entryPrice()).isEqualByComparingTo("1.1004");                  // 1.1002 + 20 points, no slippage
        assertThat(t.grossPnl()).isEqualByComparingTo("960.00");                    // (1.1100 - 1.1004) / 0.00001
        assertThat(t.commission()).isEqualByComparingTo("7.00");                    // 3.5 x 1 lot x 2 sides
        assertThat(t.netPnl()).isEqualByComparingTo("953.00");
        assertThat(r.summary().endingBalance()).isEqualByComparingTo("10953.00");
    }

    @Test
    void maxHoldingBarsClosesAtTheBarClose() {
        BacktestParams params = params(BASE, BASE.plusSeconds(3600L * 5), SpreadMode.BAR, null, "1", "0", 2);
        BacktestReport r = buyScenario("1.1010 1.1020 1.1000 1.1015", "1.1015 1.1020 1.1010 1.1015", params, new StubRisk());
        TradeRecord t = r.trades().getFirst();
        assertThat(t.exitReason()).isEqualTo("MAX_HOLD");
        assertThat(t.barsHeld()).isEqualTo(2);                                      // entry bar + 1
        assertThat(t.exitTimeUtc()).isEqualTo(close(2));
        assertThat(t.exitPrice()).isEqualByComparingTo("1.10149");                  // close 1.1015 - 1 point
    }

    @Test
    void positionStillOpenAtTheEndIsClosedAtTheLastClose() {
        BacktestReport r = buyScenario("1.1010 1.1020 1.1000 1.1015", "1.1015 1.1020 1.1010 1.1015", p(5), new StubRisk());
        TradeRecord t = r.trades().getFirst();
        assertThat(t.exitReason()).isEqualTo("END_OF_DATA");
        assertThat(t.exitTimeUtc()).isEqualTo(close(4));
        assertThat(r.counts().positionsClosedAtEndOfData()).isEqualTo(1);
        assertThat(r.warnings()).anyMatch(w -> w.contains("END_OF_DATA"));
    }

    @Test
    void riskRejectionIsRecordedAndNoTradeOpens() {
        StubRisk risk = new StubRisk();
        risk.approve = false;
        BacktestReport r = buyScenario("1.1010 1.1105 1.1000 1.1100", "1.1100 1.1100 1.1100 1.1100", p(5), risk);
        assertThat(r.trades()).isEmpty();
        assertThat(r.counts().strategyCandidates()).isEqualTo(1);
        assertThat(r.counts().riskRejected()).isEqualTo(1);
        assertThat(r.counts().tradesExecuted()).isZero();
        assertThat(r.rejectedCandidates()).hasSize(1);
        RejectedCandidate rc = r.rejectedCandidates().getFirst();
        assertThat(rc.stage()).isEqualTo("RISK");
        assertThat(rc.failedChecks()).containsExactly("stub-check");
        assertThat(rc.reasons()).containsExactly("stub-check: rejected by stub");
        assertThat(rc.signalBarCloseUtc()).isEqualTo(close(0));
        assertThat(r.summary().trades()).isZero();
        assertThat(r.summary().winRate()).isNull();
    }

    @Test
    void candidateOnTheLastBarHasNoEntryPrice() {
        List<Bar> bars = h1Bars("1.1000 1.1005 1.0995 1.1000", "1.1000 1.1005 1.0995 1.1000");
        ScriptedStrategy strategy = ScriptedStrategy.h1Only(1).at(close(1), candidate(Direction.BUY, close(1), "1.1000", "1.0950", "1.1100"));
        StubRisk risk = new StubRisk();
        BacktestReport r = run(strategy, risk, bars, p(2));
        assertThat(r.trades()).isEmpty();
        assertThat(r.counts().skippedNoNextBar()).isEqualTo(1);
        assertThat(r.rejectedCandidates().getFirst().stage()).isEqualTo("NO_NEXT_BAR");
        assertThat(risk.contexts).isEmpty();
    }

    @Test
    void candidateBeforeAWeekendGapIsSkipped() {
        // bar 0 at Friday 20:00 UTC, the next bar opens Sunday 22:00: no contiguous next bar
        Instant fri20 = Instant.parse("2025-01-10T20:00:00Z");
        Instant sun22 = Instant.parse("2025-01-12T22:00:00Z");
        List<Bar> bars = List.of(
                new Bar(fri20, fri20.plusSeconds(3600), 0, bd("1.1"), bd("1.1005"), bd("1.0995"), bd("1.1"), 1),
                new Bar(sun22, sun22.plusSeconds(3600), 0, bd("1.1"), bd("1.1005"), bd("1.0995"), bd("1.1"), 1));
        ScriptedStrategy strategy = ScriptedStrategy.h1Only(1).at(fri20.plusSeconds(3600), candidate(Direction.BUY, fri20.plusSeconds(3600), "1.1000", "1.0950", "1.1100"));
        BacktestParams p = params(fri20, sun22.plusSeconds(3600), SpreadMode.BAR, null, "1", "0", null);
        BacktestReport r = run(strategy, new StubRisk(), bars, p);
        assertThat(r.trades()).isEmpty();
        assertThat(r.counts().skippedNoNextBar()).isEqualTo(1);
        assertThat(r.coverage().get("EURUSD").getFirst().weekendGaps()).isEqualTo(1);
        assertThat(r.coverage().get("EURUSD").getFirst().otherGaps()).isZero();
    }

    @Test
    void fillOutsideTheStopsOpensNoTrade() {
        // next bar opens far below the stop: the BUY fill would already be stopped out
        List<Bar> bars = h1Bars("1.1000 1.1005 1.0995 1.1000", "1.0900 1.0920 1.0890 1.0910", "1.0910 1.0910 1.0910 1.0910");
        ScriptedStrategy strategy = ScriptedStrategy.h1Only(1).at(close(0), candidate(Direction.BUY, close(0), "1.1000", "1.0950", "1.1100"));
        BacktestReport r = run(strategy, new StubRisk(), bars, p(3));
        assertThat(r.trades()).isEmpty();
        assertThat(r.counts().skippedFillOutsideStops()).isEqualTo(1);
        assertThat(r.rejectedCandidates().getFirst().stage()).isEqualTo("FILL");
    }

    @Test
    void insufficientHistoryIsCountedAndNeverEvaluatedAsATrade() {
        // needs 5 completed bars; the data starts at the window start, so the first 4 decisions are INSUFFICIENT
        List<Bar> bars = h1Bars("1.1000 1.1005 1.0995 1.1000", "1.1000 1.1005 1.0995 1.1000", "1.1000 1.1005 1.0995 1.1000",
                "1.1000 1.1005 1.0995 1.1000", "1.1000 1.1005 1.0995 1.1000", "1.1000 1.1005 1.0995 1.1000", "1.1000 1.1005 1.0995 1.1000");
        ScriptedStrategy strategy = ScriptedStrategy.h1Only(5)
                .at(close(1), candidate(Direction.BUY, close(1), "1.1000", "1.0950", "1.1100"))   // only 2 bars: must not be reached
                .at(close(4), candidate(Direction.BUY, close(4), "1.1000", "1.0950", "1.1100"));
        BacktestReport r = run(strategy, new StubRisk(), bars, p(7));
        assertThat(r.counts().signalBarsEvaluated()).isEqualTo(7);
        assertThat(r.counts().dataNotValid()).isEqualTo(4);
        assertThat(r.counts().dataNotValidByStatus()).containsEntry("INSUFFICIENT", 4);
        assertThat(r.counts().strategyCandidates()).isEqualTo(1);                   // only the one with 5 bars
        assertThat(r.trades()).hasSize(1);
        assertThat(r.trades().getFirst().signalBarCloseUtc()).isEqualTo(close(4));
    }

    @Test
    void noLookAheadAcrossTimeframes() {
        // 12 H1 bars and 3 H4 bars from the same Monday 00:00 UTC; the H4 bar [0h,4h) closes at 04:00 and must not be visible before
        List<Bar> h1 = new java.util.ArrayList<>();
        for (int i = 0; i < 12; i++) h1.add(BacktestFixtures.h1(i, "1.1000 1.1005 1.0995 1.1000"));
        List<Bar> h4 = new java.util.ArrayList<>();
        for (int i = 0; i < 3; i++) h4.add(BacktestFixtures.h4(i, "1.1000 1.1010 1.0990 1.1000"));
        ScriptedStrategy strategy = new ScriptedStrategy(List.of(
                new TimeframeRequirement("H4", 5, 1, new IndicatorSpec(List.of(), null, null)),
                new TimeframeRequirement("H1", 5, 1, new IndicatorSpec(List.of(), null, null))));
        BacktestReport r = run(strategy, new StubRisk(), Map.of("H1", h1, "H4", h4), p(12));

        assertThat(strategy.evaluations).isEqualTo(12);
        assertThat(strategy.violations).isEmpty();
        assertThat(strategy.visibleBars.get(BASE.plusSeconds(3L * 3600))).isZero();           // 03:00: no H4 bar closed yet
        assertThat(strategy.visibleBars.get(BASE.plusSeconds(4L * 3600))).isEqualTo(1);       // 04:00: first H4 bar just closed
        assertThat(strategy.visibleBars.get(BASE.plusSeconds(7L * 3600))).isEqualTo(1);       // 07:00: second closes at 08:00
        assertThat(strategy.visibleBars.get(BASE.plusSeconds(8L * 3600))).isEqualTo(2);
        assertThat(r.counts().dataNotValidByStatus()).containsEntry("INSUFFICIENT", 3);       // 01:00, 02:00, 03:00
        assertThat(r.counts().strategyErrors()).isZero();
    }

    @Test
    void windowLimitsWhichBarsAreDecisionPoints() {
        // 6 bars loaded, window covers only bars 2..4: bars 0-1 are warm-up, bar 5 is beyond the end
        List<Bar> bars = h1Bars("1.1000 1.1005 1.0995 1.1000", "1.1000 1.1005 1.0995 1.1000", "1.1000 1.1005 1.0995 1.1000",
                "1.1000 1.1005 1.0995 1.1000", "1.1000 1.1005 1.0995 1.1000", "1.1000 1.1005 1.0995 1.1000");
        ScriptedStrategy strategy = ScriptedStrategy.h1Only(1);
        BacktestParams p = params(BASE.plusSeconds(7200), BASE.plusSeconds(3600L * 5), SpreadMode.BAR, null, "1", "0", null);
        BacktestReport r = run(strategy, new StubRisk(), bars, p);
        assertThat(strategy.evaluations).isEqualTo(3);
        assertThat(r.coverage().get("EURUSD").getFirst().barsInEvaluationWindow()).isEqualTo(4);   // loaded bars 2..5 open inside [from, ...)
    }

    @Test
    void barModeWithoutSpreadAbortsUnlessFallbackGiven() {
        List<Bar> bars = h1Bars("1.1000 1.1005 1.0995 1.1000", "1.1000 1.1005 1.0995 1.1000");
        HistoricalBarSource source = (s, tf, f, t) -> BacktestFixtures.series(s, tf, bars, null);
        BacktestEngine engine = new BacktestEngine(source, NO_INDICATORS, new StubRisk());
        assertThatThrownBy(() -> engine.run("x", Instant.now(), p(2), ScriptedStrategy.h1Only(1), Map.of("EURUSD", EURUSD), "TEST FIXTURE"))
                .isInstanceOf(BacktestDataException.class).hasMessageContaining("has no spread");
        BacktestParams fallback = params(BASE, BASE.plusSeconds(7200), SpreadMode.BAR, 15, "1", "0", null);
        BacktestReport r = engine.run("x", Instant.now(), fallback, ScriptedStrategy.h1Only(1), Map.of("EURUSD", EURUSD), "TEST FIXTURE");
        assertThat(r.counts().signalBarsEvaluated()).isEqualTo(2);
        assertThat(r.warnings()).anyMatch(w -> w.contains("fixed fallback of 15 points is used"));
    }

    @Test
    void barModeTreatsZeroSpreadAsUnavailableUnlessPositiveFallbackGiven() {
        List<Bar> bars = h1Bars("1.1000 1.1005 1.0995 1.1000", "1.1000 1.1005 1.0995 1.1000");
        HistoricalBarSource source = (s, tf, f, t) -> BacktestFixtures.series(s, tf, bars, 0);
        BacktestEngine engine = new BacktestEngine(source, NO_INDICATORS, new StubRisk());
        assertThatThrownBy(() -> engine.run("x", Instant.now(), p(2), ScriptedStrategy.h1Only(1), Map.of("EURUSD", EURUSD), "TEST FIXTURE"))
                .isInstanceOf(BacktestDataException.class).hasMessageContaining("has zero spread")
                .hasMessageContaining("not treated as free execution");

        BacktestParams fallback = params(BASE, BASE.plusSeconds(7200), SpreadMode.BAR, 15, "1", "0", null);
        BacktestReport report = engine.run("x", Instant.now(), fallback, ScriptedStrategy.h1Only(1), Map.of("EURUSD", EURUSD), "TEST FIXTURE");
        assertThat(report.counts().signalBarsEvaluated()).isEqualTo(2);
        assertThat(report.warnings()).anyMatch(w -> w.contains("fixed fallback of 15 points is used"));
    }

    @Test
    void emptyHistoryAbortsTheRun() {
        HistoricalBarSource source = (s, tf, f, t) -> BacktestFixtures.series(s, tf, List.of(), 10);
        BacktestEngine engine = new BacktestEngine(source, NO_INDICATORS, new StubRisk());
        assertThatThrownBy(() -> engine.run("x", Instant.now(), p(2), ScriptedStrategy.h1Only(1), Map.of("EURUSD", EURUSD), "TEST FIXTURE"))
                .isInstanceOf(BacktestDataException.class).hasMessageContaining("no completed H1 bars for EURUSD");
    }

    @Test
    void dataProblemFromTheSourceAbortsTheRun() {
        HistoricalBarSource source = (s, tf, f, t) -> {
            throw new BacktestDataException("invalid bar for EURUSD H1: unexpected time_basis 'UTC'");
        };
        BacktestEngine engine = new BacktestEngine(source, NO_INDICATORS, new StubRisk());
        assertThatThrownBy(() -> engine.run("x", Instant.now(), p(2), ScriptedStrategy.h1Only(1), Map.of("EURUSD", EURUSD), "TEST FIXTURE"))
                .isInstanceOf(BacktestDataException.class).hasMessageContaining("time_basis");
    }

    @Test
    void indicatorFailureAbortsTheRun() {
        IndicatorProvider failing = (s, tf, bars, spec) -> {
            throw new IndicatorProvider.IndicatorUnavailableException("python down");
        };
        List<Bar> bars = h1Bars("1.1000 1.1005 1.0995 1.1000", "1.1000 1.1005 1.0995 1.1000");
        HistoricalBarSource source = (s, tf, f, t) -> BacktestFixtures.series(s, tf, bars, 10);
        BacktestEngine engine = new BacktestEngine(source, failing, new StubRisk());
        assertThatThrownBy(() -> engine.run("x", Instant.now(), p(2), ScriptedStrategy.h1Only(1), Map.of("EURUSD", EURUSD), "TEST FIXTURE"))
                .isInstanceOf(BacktestDataException.class).hasMessageContaining("python down");
    }

    @Test
    void reportRecordsAssumptionsParametersAndSpecSnapshot() {
        BacktestReport r = buyScenario("1.1010 1.1105 1.1000 1.1100", "1.1100 1.1100 1.1100 1.1100", p(5), new StubRisk());
        assertThat(r.assumptions()).anyMatch(a -> a.contains("stop-loss is taken"));
        assertThat(r.parameters().slippagePoints()).isEqualByComparingTo("1");
        assertThat(r.parameters().spreadMode()).isEqualTo(SpreadMode.BAR);
        assertThat(r.specs()).containsKey("EURUSD");
        assertThat(r.specSource()).isEqualTo("TEST FIXTURE");
        assertThat(r.riskEngine()).isEqualTo("StubRisk");
        assertThat(r.riskParameters()).containsEntry("stub", true);
        assertThat(r.perInstrument()).containsKey("EURUSD");
        assertThat(r.perSession()).containsKey("ASIA");
        assertThat(r.perMonth()).containsKey("2025-01");
        assertThat(r.equityCurve()).hasSize(2);                                      // start + one closed trade
        assertThat(r.equityCurveDaily()).isNotEmpty();
        assertThat(r.coverage().get("EURUSD").getFirst().bars()).isEqualTo(5);
    }

    // ── swap, per-side and costs (requirement H) ───────────────────────────

    /** 96 flat H1 bars Mon 00:00 .. Fri 00:00; the position stays open and pays rollover each night. */
    private static List<Bar> fourFlatDays() {
        List<Bar> bars = new java.util.ArrayList<>();
        for (int i = 0; i < 96; i++) bars.add(BacktestFixtures.h1(i, "1.1000 1.1005 1.0995 1.1000"));
        return bars;
    }

    private static BacktestParams withSwap(BacktestParams base, String longSwap, String shortSwap) {
        return new BacktestParams(base.strategyId(), base.symbols(), base.fromUtc(), base.toUtc(), base.initialBalance(),
                base.accountCurrency(), base.spreadMode(), base.fixedSpreadPoints(), base.slippagePoints(),
                base.commissionPerLotPerSide(), base.maxHoldingBars(), base.staleGraceSeconds(),
                Map.of("EURUSD", new BacktestParams.SwapRate(bd(longSwap), bd(shortSwap))));
    }

    @Test
    void swapIsChargedPerRolloverNightAndWednesdayCountsTriple() {
        List<Bar> bars = fourFlatDays();
        ScriptedStrategy strategy = ScriptedStrategy.h1Only(1)
                .at(close(0), candidate(Direction.BUY, close(0), "1.1000", "1.0950", "1.1100"));
        BacktestParams p = withSwap(params(BASE, BASE.plusSeconds(3600L * 96), SpreadMode.BAR, null, "1", "0", null),
                "-2", "-2");
        BacktestReport r = run(strategy, new StubRisk(), bars, p);

        assertThat(r.trades()).hasSize(1);
        BacktestReport.TradeRecord t = r.trades().getFirst();
        assertThat(t.exitReason()).isEqualTo("END_OF_DATA");
        // Mon 01:00 .. Fri 00:00 crosses Mon/Tue/Thu 21:00 (1 night each) and Wed 21:00 (3) = 6 nights x -2
        assertThat(t.swap()).isEqualByComparingTo("-12.00");
        // gross (1.1000 - 1.10011) / 0.00001 = -11; net = gross + swap
        assertThat(t.netPnl()).isEqualByComparingTo("-23.00");
        assertThat(r.costs().swap()).isEqualByComparingTo("-12.00");
        assertThat(r.costs().complete()).isTrue();
        assertThat(r.costModel()).containsEntry("swap", "ASSUMED per-lot nightly rates, Wednesday x3");
    }

    @Test
    void missingSwapRatesAreLabeledNotModelledAndIncomplete() {
        List<Bar> bars = fourFlatDays();
        ScriptedStrategy strategy = ScriptedStrategy.h1Only(1)
                .at(close(0), candidate(Direction.BUY, close(0), "1.1000", "1.0950", "1.1100"));
        BacktestReport r = run(strategy, new StubRisk(), bars, p(96));

        BacktestReport.TradeRecord t = r.trades().getFirst();
        assertThat(t.swap()).isEqualByComparingTo("0");
        assertThat(r.costs().complete()).isFalse();
        assertThat(r.costModel()).containsEntry("swap", "NOT MODELLED (no rates supplied)");
        assertThat(r.warnings()).anyMatch(w -> w.contains("INCOMPLETE COST DATA"));
    }

    @Test
    void spreadSlippageAndCommissionCostsAreReportedPerTradeAndInTotal() {
        BacktestParams params = params(BASE, BASE.plusSeconds(3600L * 5), SpreadMode.BAR, null, "1", "3.5", null);
        BacktestReport r = buyScenario("1.1010 1.1105 1.1000 1.1100", "1.1100 1.1100 1.1100 1.1100", params, new StubRisk());
        BacktestReport.TradeRecord t = r.trades().getFirst();
        assertThat(t.spreadCost()).isEqualByComparingTo("10.00");     // 10 points x 1 lot
        assertThat(t.slippageCost()).isEqualByComparingTo("1.00");    // entry only (TP fill is exact)
        assertThat(t.commission()).isEqualByComparingTo("7.00");
        assertThat(r.costs().spread()).isEqualByComparingTo("10.00");
        assertThat(r.costs().slippage()).isEqualByComparingTo("1.00");
        assertThat(r.costs().commission()).isEqualByComparingTo("7.00");
        assertThat(r.costs().total()).isEqualByComparingTo("18.00");
        assertThat(r.costs().averageHoldingHours()).isEqualByComparingTo("2.00");    // entry bar 1 open, exit bar 2 close
    }

    @Test
    void buyAndSellTradesAreReportedPerSide() {
        List<Bar> bars = h1Bars(
                "1.1000 1.1005 1.0995 1.1000",   // 0: BUY signal
                "1.1002 1.1020 1.0990 1.1010",   // 1: BUY entry
                "1.1010 1.1105 1.1000 1.1100",   // 2: BUY TP
                "1.1000 1.1005 1.0995 1.1000",   // 3: SELL signal
                "1.1000 1.1010 1.0990 1.1000",   // 4: SELL entry
                "1.1040 1.1060 1.1030 1.1050",   // 5: SELL stopped (ask high >= SL)
                "1.1000 1.1005 1.0995 1.1000");
        ScriptedStrategy strategy = ScriptedStrategy.h1Only(1)
                .at(close(0), candidate(Direction.BUY, close(0), "1.1000", "1.0950", "1.1100"))
                .at(close(3), candidate(Direction.SELL, close(3), "1.1000", "1.1050", "1.0900"));
        BacktestReport r = run(strategy, new StubRisk(), bars, p(6));

        assertThat(r.trades()).hasSize(2);
        assertThat(r.trades().getFirst().side()).isEqualTo("BUY");
        assertThat(r.trades().getLast().side()).isEqualTo("SELL");
        assertThat(r.perSide()).containsKeys("BUY", "SELL");
        assertThat(r.perSide().get("BUY").trades()).isEqualTo(1);
        assertThat(r.perSide().get("SELL").trades()).isEqualTo(1);
        // the SELL trade pays the spread on exit, the BUY on entry
        assertThat(r.trades().getFirst().spreadCost()).isEqualByComparingTo("10.00");
        assertThat(r.trades().getLast().spreadCost()).isEqualByComparingTo("10.00");
        assertThat(r.trades().getLast().holdingHours()).isEqualByComparingTo("2.00");
    }
}
