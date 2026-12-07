package com.loriginal.lft.risk;

import com.loriginal.lft.broker.BrokerAccount;
import com.loriginal.lft.broker.BrokerPosition;
import com.loriginal.lft.broker.SymbolSpec;
import com.loriginal.lft.risk.api.RiskContext;
import com.loriginal.lft.risk.api.RiskDecision;
import com.loriginal.lft.risk.api.TradeIntent;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** SYNTHETIC deterministic fixtures modelled on MetaQuotes-Demo specs (not real market data). */
final class RiskFixtures {

    /** Wednesday 2026-12-09 10:00 UTC. */
    static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");

    private RiskFixtures() {
    }

    static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    /** Mutable spec builder; defaults are EURUSD on a USD account. */
    static final class Spec {
        String symbol = "EURUSD";
        Integer digits = 5;
        BigDecimal point = d("0.00001");
        BigDecimal tickSize = d("0.00001");
        BigDecimal tickValue = d("1.0");
        BigDecimal tickValueLoss = d("1.0");
        BigDecimal contract = d("100000");
        BigDecimal volMin = d("0.01");
        BigDecimal volMax = d("100");
        BigDecimal volStep = d("0.01");
        String base = "EUR";
        String profit = "USD";
        Integer stops = 10;
        String mode = "FULL";
        BigDecimal bid = d("1.10000");
        BigDecimal ask = d("1.10010");

        SymbolSpec build() {
            return new SymbolSpec(symbol, digits, point, tickSize, tickValue, tickValue, tickValueLoss, contract, volMin,
                    volMax, volStep, base, profit, profit, stops, 0, 10, mode, 2, bid, ask, 1_796_810_400_000L);
        }

        Spec with(Consumer<Spec> c) {
            c.accept(this);
            return this;
        }
    }

    static Spec eurusd() {
        return new Spec();
    }

    static Spec gbpusd() {
        return new Spec().with(s -> {
            s.symbol = "GBPUSD";
            s.base = "GBP";
            s.bid = d("1.30000");
            s.ask = d("1.30010");
        });
    }

    static Spec usdjpy() {
        return new Spec().with(s -> {
            s.symbol = "USDJPY";
            s.digits = 3;
            s.point = d("0.001");
            s.tickSize = d("0.001");
            s.tickValue = d("0.63");
            s.tickValueLoss = d("0.63");
            s.base = "USD";
            s.profit = "JPY";
            s.bid = d("150.000");
            s.ask = d("150.010");
        });
    }

    static Spec xauusd() {
        return new Spec().with(s -> {
            s.symbol = "XAUUSD";
            s.digits = 2;
            s.point = d("0.01");
            s.tickSize = d("0.01");
            s.tickValue = d("1.0");
            s.tickValueLoss = d("1.0");
            s.contract = d("100");
            s.base = "XAU";
            s.profit = "USD";
            s.stops = 0;
            s.bid = d("2000.00");
            s.ask = d("2000.30");
        });
    }

    static BrokerAccount account(String balance, String equity) {
        return new BrokerAccount(116728040L, "MetaQuotes-Demo", "MetaQuotes Ltd.", "USD", d(balance), d(equity),
                BigDecimal.ZERO, d(equity), null, 100, "DEMO", true, true);
    }

    static BrokerPosition position(long ticket, String symbol, String type, String volume, String open, String sl,
                                   String profit, String swap) {
        return new BrokerPosition(ticket, ticket, symbol, type, d(volume), d(open), sl == null ? null : d(sl), null,
                d(open), d(profit), d(swap), 1_796_800_000L, null, 0L, "t");
    }

    /** Context under test; every field can be changed before {@link #ctx()}. */
    static final class Fx {
        BrokerAccount account = account("10000", "10000");
        Spec eur = eurusd();
        final List<Spec> others = new ArrayList<>();
        final List<BrokerPosition> positions = new ArrayList<>();
        BigDecimal realized = BigDecimal.ZERO;
        BigDecimal dayStart = d("10000");
        BigDecimal peak = null;
        boolean kill = false;
        Instant now = NOW;
        boolean omitEurSpec = false;

        Fx spec(Consumer<Spec> c) {
            c.accept(eur);
            return this;
        }

        RiskContext ctx() {
            Map<String, SymbolSpec> specs = new LinkedHashMap<>();
            if (!omitEurSpec) {
                specs.put("EURUSD", eur.build());
            }
            others.forEach(o -> specs.put(o.symbol, o.build()));
            return new RiskContext(account, specs, positions, realized, dayStart, peak, kill, now);
        }
    }

    /** Intent with strategy preparation hints (reward:risk target and maximum stop distance). */
    static TradeIntent intent(String symbol, TradeIntent.Side side, String ref, String sl, String tp, String rr, String maxStop) {
        return new TradeIntent("trend-pullback-v1", "1", "cand-1", symbol, side, ref == null ? null : d(ref),
                sl == null ? null : d(sl), tp == null ? null : d(tp), NOW.minusSeconds(60),
                rr == null ? null : d(rr), maxStop == null ? null : d(maxStop));
    }

    static TradeIntent intent(String symbol, TradeIntent.Side side, String ref, String sl, String tp) {
        return intent(symbol, side, ref, sl, tp, null, null);
    }

    /** EURUSD BUY at ask 1.10010, stop 200 ticks away, target 400 ticks away (R:R 2.0), hints included. */
    static TradeIntent buy() {
        return intent("EURUSD", TradeIntent.Side.BUY, "1.10010", "1.09810", "1.10410", "2.0", "0.00210");
    }

    /** EURUSD SELL at bid 1.10000, stop 200 ticks away, target 400 ticks away (R:R 2.0), hints included. */
    static TradeIntent sell() {
        return intent("EURUSD", TradeIntent.Side.SELL, "1.10000", "1.10200", "1.09600", "2.0", "0.00210");
    }

    static RiskParameters params(List<String> sessions, boolean weekend, List<String> currencies) {
        RiskParameters p = RiskParameters.defaults();
        return new RiskParameters(p.riskPerTradePercent(), p.dailyLossLimitPercent(), p.maxOpenPositions(),
                p.maxAggregateOpenRiskPercent(), p.maxPositionsPerInstrument(), p.minRewardRisk(),
                p.maxCurrencyOpenRiskPercent(), p.maxFloatingDrawdownPercent(), p.maxPeakDrawdownPercent(),
                p.maxSpreadFractionOfStop(), p.maxEntryDeviationFractionOfStop(), sessions, weekend, currencies,
                p.requireDemoAccount());
    }

    static RiskDecision.RiskCheck check(RiskDecision d, String name) {
        return d.checks().stream().filter(c -> c.name().equals(name)).findFirst()
                .orElseThrow(() -> new AssertionError("no check '" + name + "' in " + d.checks().stream()
                        .map(RiskDecision.RiskCheck::name).toList()));
    }

    static List<String> failed(RiskDecision d) {
        return d.checks().stream().filter(c -> !c.passed()).map(RiskDecision.RiskCheck::name).toList();
    }
}
