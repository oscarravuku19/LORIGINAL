package com.loriginal.lft.backtest;

import com.loriginal.lft.broker.SymbolSpec;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Result of one historical simulation. {@code resultType} is always {@value #RESULT_TYPE}: this is NOT live or demo
 * trading performance and NOT evidence of profitability.
 */
public record BacktestReport(
        String id,
        String resultType,
        String disclaimer,
        Instant createdAt,
        String strategyId,
        String strategyName,
        String strategyVersion,
        String signalTimeframe,
        Map<String, Object> strategyParameters,
        BacktestParams parameters,
        String riskEngine,
        Map<String, Object> riskParameters,
        String specSource,
        Map<String, SymbolSpec> specs,
        Metrics summary,
        boolean insufficientSample,
        Map<String, Metrics> perInstrument,
        Map<String, Metrics> perSession,
        Map<String, Metrics> perMonth,
        List<EquityPoint> equityCurve,
        List<EquityPoint> equityCurveDaily,
        Map<String, List<SeriesCoverage>> coverage,
        Counts counts,
        List<TradeRecord> trades,
        List<RejectedCandidate> rejectedCandidates,
        List<String> assumptions,
        List<String> warnings,
        Map<String, Metrics> perSide,
        CostSummary costs,
        Map<String, String> costModel,
        Map<String, Integer> rejectionReasons
) {
    public static final String RESULT_TYPE = "BACKTEST";

    /**
     * Cost and holding statistics over all closed trades (account currency). Spread is paid once per trade (BUY at
     * entry, SELL at exit); slippage on entry and on stop/market exits; swap per the assumed rates (0 when not modelled).
     *
     * @param complete false when any cost component is not modelled (see {@code costModel})
     */
    public record CostSummary(BigDecimal spread, BigDecimal commission, BigDecimal swap, BigDecimal slippage, BigDecimal total,
                              BigDecimal averageHoldingHours, BigDecimal averagePlannedRewardRisk, boolean complete) {
    }

    public static final String DISCLAIMER = "BACKTEST on historical MT5 demo-server data with simulated fills, spread, slippage and "
            + "commission. This is not live or demo trading performance and is not proof of profitability. Past simulated results do "
            + "not predict future results. Sample sizes below " + MetricsCalculator.MIN_SAMPLE + " trades are not statistically meaningful.";

    /**
     * Performance statistics. Money values are in the account currency. {@code winRate} and the return/drawdown
     * percentages are percent (12.5 = 12.5 %). {@code profitFactor} is null when there is no losing trade.
     * Drawdown is measured on the closed-trade equity curve (start = initial balance); {@code mtm*} is measured on
     * equity marked to market at every signal-bar close (only filled for the overall summary).
     */
    public record Metrics(
            int trades,
            int wins,
            int losses,
            int breakeven,
            BigDecimal winRate,
            BigDecimal grossProfit,
            BigDecimal grossLoss,
            BigDecimal profitFactor,
            BigDecimal netProfit,
            BigDecimal netReturnPercent,
            BigDecimal endingBalance,
            BigDecimal averageWin,
            BigDecimal averageLoss,
            BigDecimal payoffRatio,
            BigDecimal averageR,
            BigDecimal averageWinR,
            BigDecimal averageLossR,
            BigDecimal averageAchievedRR,
            int maxConsecutiveLosses,
            BigDecimal maxDrawdown,
            BigDecimal maxDrawdownPercent,
            BigDecimal mtmMaxDrawdown,
            BigDecimal mtmMaxDrawdownPercent,
            boolean insufficientSample
    ) {
        public Metrics withMtm(BigDecimal drawdown, BigDecimal drawdownPercent) {
            return new Metrics(trades, wins, losses, breakeven, winRate, grossProfit, grossLoss, profitFactor, netProfit,
                    netReturnPercent, endingBalance, averageWin, averageLoss, payoffRatio, averageR, averageWinR, averageLossR,
                    averageAchievedRR, maxConsecutiveLosses, maxDrawdown, maxDrawdownPercent, drawdown, drawdownPercent,
                    insufficientSample);
        }
    }

    public record EquityPoint(Instant time, BigDecimal equity) {
    }

    public record RiskSummary(String outcome, BigDecimal volume, BigDecimal riskAmount, BigDecimal riskPercent,
                              BigDecimal rewardRisk, List<String> failedChecks, List<String> reasons) {
    }

    /**
     * One simulated trade. Entry is at the open of the bar after the signal bar. Intrabar exits carry the bar
     * close time (the real intrabar time is unknown); gap exits carry the bar open time.
     */
    public record TradeRecord(
            int number,
            String symbol,
            String side,
            Instant signalBarCloseUtc,
            Instant entryTimeUtc,
            BigDecimal entryPrice,
            Instant exitTimeUtc,
            BigDecimal exitPrice,
            BigDecimal volume,
            BigDecimal stopLoss,
            BigDecimal takeProfit,
            String exitReason,
            int barsHeld,
            BigDecimal grossPnl,
            BigDecimal commission,
            BigDecimal netPnl,
            BigDecimal plannedRisk,
            BigDecimal rMultiple,
            String session,
            RiskSummary risk,
            BigDecimal spreadCost,
            BigDecimal slippageCost,
            BigDecimal swap,
            BigDecimal holdingHours
    ) {
        /** Trade without a cost breakdown (costs 0, holding time from the timestamps). */
        public TradeRecord(int number, String symbol, String side, Instant signalBarCloseUtc, Instant entryTimeUtc, BigDecimal entryPrice,
                           Instant exitTimeUtc, BigDecimal exitPrice, BigDecimal volume, BigDecimal stopLoss, BigDecimal takeProfit,
                           String exitReason, int barsHeld, BigDecimal grossPnl, BigDecimal commission, BigDecimal netPnl,
                           BigDecimal plannedRisk, BigDecimal rMultiple, String session, RiskSummary risk) {
            this(number, symbol, side, signalBarCloseUtc, entryTimeUtc, entryPrice, exitTimeUtc, exitPrice, volume, stopLoss, takeProfit,
                    exitReason, barsHeld, grossPnl, commission, netPnl, plannedRisk, rMultiple, session, risk, BigDecimal.ZERO,
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.valueOf(java.time.Duration.between(entryTimeUtc, exitTimeUtc).toMinutes())
                            .divide(BigDecimal.valueOf(60), 2, java.math.RoundingMode.HALF_EVEN));
        }
    }

    /** A strategy candidate that did not become a trade. {@code stage}: RISK, FILL, NO_NEXT_BAR or INVALID_CANDIDATE. */
    public record RejectedCandidate(
            String symbol,
            String side,
            Instant signalBarCloseUtc,
            BigDecimal entryReference,
            BigDecimal stopLoss,
            BigDecimal takeProfit,
            String stage,
            List<String> reasons,
            List<String> failedChecks
    ) {
    }

    public record Gap(Instant fromCloseUtc, Instant toOpenUtc, long missingBars) {
    }

    /** Data actually used for one timeframe, including the warm-up before {@code fromUtc}. */
    public record SeriesCoverage(
            String timeframe,
            Instant requestedFromUtc,
            Instant requestedToUtc,
            Instant firstBarOpenUtc,
            Instant lastBarCloseUtc,
            int bars,
            int barsInEvaluationWindow,
            int weekendGaps,
            int otherGaps,
            long missingBarsInOtherGaps,
            List<Gap> largestOtherGaps,
            int droppedNotClosed,
            int zeroOrMissingSpreadBars
    ) {
    }

    public record Counts(
            int signalBarsEvaluated,
            int strategyCandidates,
            int noTrade,
            int dataNotValid,
            Map<String, Integer> dataNotValidByStatus,
            int strategyErrors,
            int riskApproved,
            int riskRejected,
            int skippedNoNextBar,
            int skippedFillOutsideStops,
            int tradesExecuted,
            int positionsClosedAtEndOfData
    ) {
    }
}
