package com.loriginal.lft.backtest;

import com.loriginal.lft.broker.SymbolSpec;
import com.loriginal.lft.risk.api.RiskContext;
import com.loriginal.lft.risk.api.RiskDecision;
import com.loriginal.lft.risk.api.RiskDecision.RiskCheck;
import com.loriginal.lft.risk.api.RiskEngine;
import com.loriginal.lft.risk.api.TradeIntent;
import com.loriginal.lft.strategies.engine.Bar;
import com.loriginal.lft.strategies.engine.DataStatus;
import com.loriginal.lft.strategies.engine.IndicatorSpec;
import com.loriginal.lft.strategies.engine.MarketSnapshot;
import com.loriginal.lft.strategies.engine.Strategy;
import com.loriginal.lft.strategies.engine.StrategyDecision;
import com.loriginal.lft.strategies.engine.StrategyDecision.Direction;
import com.loriginal.lft.strategies.engine.StrategyDecision.Status;
import com.loriginal.lft.strategies.engine.StrategyDecision.Trend;
import com.loriginal.lft.strategies.engine.StrategyInput;
import com.loriginal.lft.strategies.engine.TimeframeRequirement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * SYNTHETIC test fixtures. Every price below is invented to exercise the simulator arithmetic. Nothing here is market
 * data and nothing derived from it may ever be reported as performance.
 */
final class BacktestFixtures {

    /** A Monday 00:00 UTC. */
    static final Instant BASE = Instant.parse("2025-01-06T00:00:00Z");
    static final SymbolSpec EURUSD = new SymbolSpec("EURUSD", 5, bd("0.00001"), bd("0.00001"), bd("1"), null, null, bd("100000"),
            bd("0.01"), bd("100"), bd("0.01"), "EUR", "USD", "EUR", 0, 0, 10, "FULL", 1, bd("1.1"), bd("1.1001"), 0L);

    private BacktestFixtures() {
    }

    static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    /** H1 bar number {@code i} counted from {@link #BASE}; {@code ohlc} = "open high low close". */
    static Bar h1(int i, String ohlc) {
        return bar(3600L, i, ohlc);
    }

    static Bar h4(int i, String ohlc) {
        return bar(14_400L, i, ohlc);
    }

    static Bar bar(long tfSeconds, int i, String ohlc) {
        String[] p = ohlc.trim().split("\\s+");
        Instant open = BASE.plusSeconds(tfSeconds * i);
        return new Bar(open, open.plusSeconds(tfSeconds), open.getEpochSecond() + 7200, bd(p[0]), bd(p[1]), bd(p[2]), bd(p[3]), 100);
    }

    static List<Bar> h1Bars(String... ohlc) {
        List<Bar> out = new ArrayList<>();
        for (int i = 0; i < ohlc.length; i++) out.add(h1(i, ohlc[i]));
        return out;
    }

    static HistoricalSeries series(String symbol, String tf, List<Bar> bars, Integer spreadPoints) {
        List<Integer> barSpreads = bars.stream().map(b -> spreadPoints).toList();
        List<Instant> firstTickTimes = bars.stream().map(Bar::openTimeUtc).toList();
        List<Integer> firstTickSpreads = bars.stream().map(b -> spreadPoints).toList();
        return new HistoricalSeries(symbol, tf, bars, barSpreads, firstTickTimes, firstTickSpreads, 0, 1);
    }

    static BacktestParams params(Instant from, Instant to, SpreadMode mode, Integer fixedSpread, String slippage, String commission,
                                 Integer maxHold) {
        return new BacktestParams("scripted-v1", List.of("EURUSD"), from, to, bd("10000"), "USD", mode, fixedSpread, bd(slippage),
                bd(commission), maxHold, 300);
    }

    static BacktestParams barSpreadParams(int bars) {
        return params(BASE, BASE.plusSeconds(3600L * bars), SpreadMode.BAR, null, "1", "0", null);
    }

    static Instant close(int h1BarIndex) {
        return BASE.plusSeconds(3600L * (h1BarIndex + 1));
    }

    static StrategyDecision candidate(Direction dir, Instant evaluatedAt, String entryRef, String sl, String tp) {
        return decision(Status.CANDIDATE, dir, evaluatedAt, bd(entryRef), bd(sl), bd(tp));
    }

    static StrategyDecision decision(Status status, Direction dir, Instant at, BigDecimal entry, BigDecimal sl, BigDecimal tp) {
        return new StrategyDecision("scripted-v1", "1.0.0", "EURUSD", "H1", status, dir, Trend.UNKNOWN, entry, sl, tp, null, Map.of(),
                Map.of(), Map.of(), List.of(), List.of("scripted"), at);
    }

    /** Strategy stub: returns a scripted decision at scripted decision times and records any look-ahead it can observe. */
    static final class ScriptedStrategy implements Strategy {
        final Map<Instant, StrategyDecision> script = new HashMap<>();
        final List<TimeframeRequirement> requirements;
        final List<String> violations = new ArrayList<>();
        final Map<Instant, Integer> visibleBars = new HashMap<>();
        int evaluations;

        ScriptedStrategy(List<TimeframeRequirement> requirements) {
            this.requirements = requirements;
        }

        static ScriptedStrategy h1Only(int minBars) {
            return new ScriptedStrategy(List.of(new TimeframeRequirement("H1", Math.max(5, minBars), minBars, new IndicatorSpec(List.of(), null, null))));
        }

        ScriptedStrategy at(Instant t, StrategyDecision d) {
            script.put(t, d);
            return this;
        }

        @Override public String id() { return "scripted-v1"; }
        @Override public String name() { return "Scripted test strategy (SYNTHETIC)"; }
        @Override public String version() { return "1.0.0"; }
        @Override public String description() { return "test stub"; }
        @Override public String signalTimeframe() { return "H1"; }
        @Override public List<TimeframeRequirement> requirements() { return requirements; }
        @Override public Map<String, Object> parameters() { return Map.of("fixture", "synthetic"); }

        @Override
        public StrategyDecision evaluate(StrategyInput input) {
            evaluations++;
            boolean valid = true;
            for (MarketSnapshot m : input.snapshots().values()) {
                for (Bar b : m.bars()) {
                    if (b.closeTimeUtc().isAfter(input.evaluatedAt()) || b.openTimeUtc().isAfter(input.evaluatedAt())) {
                        violations.add(m.timeframe() + " bar " + b.openTimeUtc() + " visible at " + input.evaluatedAt());
                    }
                }
                if (m.timeframe().equals("H4")) visibleBars.put(input.evaluatedAt(), m.bars().size());
                valid &= m.quality().status() == DataStatus.VALID;
            }
            if (!valid) {
                return decision(Status.DATA_NOT_VALID, Direction.NONE, input.evaluatedAt(), null, null, null);
            }
            StrategyDecision d = script.get(input.evaluatedAt());
            return d != null ? d : decision(Status.NO_TRADE, Direction.NONE, input.evaluatedAt(), null, null, null);
        }
    }

    /** Risk engine stub: fixed volume, planned risk = |entryReference - SL| in money, optional rejection. Records every call. */
    static final class StubRisk implements RiskEngine {
        BigDecimal volume = BigDecimal.ONE;
        boolean approve = true;
        final List<RiskContext> contexts = new ArrayList<>();
        final List<TradeIntent> intents = new ArrayList<>();

        @Override
        public RiskDecision evaluate(TradeIntent intent, RiskContext ctx) {
            contexts.add(ctx);
            intents.add(intent);
            if (!approve) {
                return new RiskDecision(RiskDecision.Outcome.REJECTED, intent.symbol(), intent.side(), null, null, null, null, "USD",
                        List.of(new RiskCheck("stub-check", false, "rejected by stub")), List.of("stub-check: rejected by stub"),
                        Map.of("stub", true), ctx.now());
            }
            SymbolSpec s = ctx.specs().get(intent.symbol());
            BigDecimal risk = intent.entryReference().subtract(intent.stopLoss()).abs().divide(s.tradeTickSize(), 8, RoundingMode.HALF_EVEN)
                    .multiply(s.tradeTickValue()).multiply(volume).setScale(2, RoundingMode.HALF_EVEN);
            return new RiskDecision(RiskDecision.Outcome.APPROVED, intent.symbol(), intent.side(), volume, risk, bd("0.25"), bd("2"), "USD",
                    List.of(new RiskCheck("stub-check", true, "ok")), List.of("approved by stub"), Map.of("stub", true), ctx.now());
        }
    }
}
