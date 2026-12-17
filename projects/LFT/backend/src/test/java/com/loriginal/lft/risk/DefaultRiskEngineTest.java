package com.loriginal.lft.risk;

import com.loriginal.lft.broker.BrokerAccount;
import com.loriginal.lft.risk.RiskFixtures.Fx;
import com.loriginal.lft.risk.RiskFixtures.Spec;
import com.loriginal.lft.risk.api.RiskContext;
import com.loriginal.lft.risk.api.RiskDecision;
import com.loriginal.lft.risk.api.TradeIntent;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static com.loriginal.lft.risk.RiskFixtures.NOW;
import static com.loriginal.lft.risk.RiskFixtures.buy;
import static com.loriginal.lft.risk.RiskFixtures.check;
import static com.loriginal.lft.risk.RiskFixtures.d;
import static com.loriginal.lft.risk.RiskFixtures.failed;
import static com.loriginal.lft.risk.RiskFixtures.intent;
import static com.loriginal.lft.risk.RiskFixtures.position;
import static com.loriginal.lft.risk.RiskFixtures.sell;
import static org.assertj.core.api.Assertions.assertThat;

/** Pure engine behaviour on SYNTHETIC fixtures (MetaQuotes-Demo-like specs, USD account). */
class DefaultRiskEngineTest {

    private final DefaultRiskEngine engine = new DefaultRiskEngine(RiskParameters.defaults());

    /** Downstream checks that need the sized risk fail closed (UNKNOWN), never count it as zero. */
    private static final List<String> CANNOT_EVALUATE = List.of("aggregate-open-risk", "currency-exposure", "daily-loss");

    private RiskDecision run(Fx fx, TradeIntent i) {
        return engine.evaluate(i, fx.ctx());
    }

    // ---- baseline, order, determinism ------------------------------------------------------------

    @Test
    void baselineBuyIsApprovedWithExactSizing() {
        RiskDecision d = run(new Fx(), buy());

        assertThat(d.approved()).isTrue();
        assertThat(d.volume()).isEqualByComparingTo("0.12");       // 25 / 200 = 0.125 -> rounded DOWN
        assertThat(d.riskAmount()).isEqualByComparingTo("24.00");
        assertThat(d.riskPercent()).isEqualByComparingTo("0.24");
        assertThat(d.rewardRisk()).isEqualByComparingTo("2.0");
        assertThat(d.accountCurrency()).isEqualTo("USD");
        assertThat(d.evaluatedAt()).isEqualTo(NOW);
        assertThat(d.parameters()).containsEntry("riskPerTradePercent", d("0.25"));
    }

    @Test
    void checksRunInTheDocumentedOrder() {
        RiskDecision d = run(new Fx(), buy());
        assertThat(d.checks()).extracting(RiskDecision.RiskCheck::name).containsExactly(
                "kill-switch", "account", "instrument-spec", "symbol-trade-mode", "stops-present", "stops-side",
                "stops-level", "entry-deviation", "reward-risk", "spread", "session", "position-sizing",
                "open-position-stops", "position-count", "instrument-count", "aggregate-open-risk",
                "currency-exposure", "daily-loss", "floating-drawdown", "peak-drawdown");
        assertThat(d.checks()).allMatch(RiskDecision.RiskCheck::passed);
    }

    @Test
    void baselineSellIsApproved() {
        RiskDecision d = run(new Fx(), sell());
        assertThat(d.approved()).as(d.reasons().toString()).isTrue();
        assertThat(d.volume()).isEqualByComparingTo("0.12");
    }

    @Test
    void sameInputsGiveEqualDecisions() {
        Fx fx = new Fx();
        fx.others.add(RiskFixtures.gbpusd());
        fx.positions.add(position(1, "GBPUSD", "BUY", "0.15", "1.30000", "1.29800", "-3", "0"));
        RiskDecision a = engine.evaluate(buy(), fx.ctx());
        RiskDecision b = engine.evaluate(buy(), fx.ctx());
        RiskDecision c = new DefaultRiskEngine(RiskParameters.defaults()).evaluate(buy(), fx.ctx());
        assertThat(a).isEqualTo(b).isEqualTo(c);
    }

    // ---- kill switch / account ----------------------------------------------------------------------

    @Test
    void killSwitchRejects() {
        Fx fx = new Fx();
        fx.kill = true;
        RiskDecision d = run(fx, buy());
        assertThat(d.approved()).isFalse();
        assertThat(failed(d)).containsExactly("kill-switch");
        assertThat(d.reasons()).anyMatch(r -> r.startsWith("kill-switch:"));
    }

    @Test
    void nonDemoAccountRejected() {
        Fx fx = new Fx();
        BrokerAccount a = fx.account;
        fx.account = new BrokerAccount(a.login(), a.server(), a.company(), a.currency(), a.balance(), a.equity(),
                a.margin(), a.marginFree(), a.marginLevel(), a.leverage(), "REAL", true, true);
        assertThat(failed(run(fx, buy()))).contains("account");
        assertThat(failed(run(fx, buy()))).containsAll(CANNOT_EVALUATE);
    }

    @Test
    void tradeNotAllowedRejected() {
        Fx fx = new Fx();
        BrokerAccount a = fx.account;
        fx.account = new BrokerAccount(a.login(), a.server(), a.company(), a.currency(), a.balance(), a.equity(),
                a.margin(), a.marginFree(), a.marginLevel(), a.leverage(), "DEMO", false, true);
        assertThat(failed(run(fx, buy()))).contains("account").containsAll(CANNOT_EVALUATE);
    }

    @Test
    void accountCurrencyRestrictionApplies() {
        DefaultRiskEngine eurOnly = new DefaultRiskEngine(RiskFixtures.params(List.of(), false, List.of("EUR")));
        RiskDecision d = eurOnly.evaluate(buy(), new Fx().ctx());
        assertThat(failed(d)).contains("account");
        assertThat(check(d, "account").detail()).contains("USD").contains("EUR");
    }

    @Test
    void nonPositiveEquityRejectedAndNotSized() {
        Fx fx = new Fx();
        fx.account = RiskFixtures.account("10000", "0");
        RiskDecision d = run(fx, buy());
        assertThat(d.approved()).isFalse();
        assertThat(failed(d)).contains("account");
        assertThat(d.volume()).isNull();
    }

    @Test
    void missingAccountRejected() {
        Fx fx = new Fx();
        fx.account = null;
        RiskDecision d = run(fx, buy());
        assertThat(d.approved()).isFalse();
        assertThat(failed(d)).contains("account");
        assertThat(d.accountCurrency()).isNull();
    }

    // ---- instrument spec -------------------------------------------------------------------------------

    @Test
    void incompleteOrUnreliableSpecIsRejected() {
        Map<String, Consumer<Spec>> bad = new LinkedHashMap<>();
        bad.put("tick_size null", s -> s.tickSize = null);
        bad.put("tick_size zero", s -> s.tickSize = d("0"));
        bad.put("tick_size negative", s -> s.tickSize = d("-0.00001"));
        bad.put("tick_value_loss zero (no fallback when present)", s -> s.tickValueLoss = d("0"));
        bad.put("tick_value_loss negative", s -> s.tickValueLoss = d("-1"));
        bad.put("tick values both null", s -> {
            s.tickValueLoss = null;
            s.tickValue = null;
        });
        bad.put("fallback tick_value zero", s -> {
            s.tickValueLoss = null;
            s.tickValue = d("0");
        });
        bad.put("volume_min null", s -> s.volMin = null);
        bad.put("volume_min zero", s -> s.volMin = d("0"));
        bad.put("volume_max below min", s -> s.volMax = d("0.005"));
        bad.put("volume_max null", s -> s.volMax = null);
        bad.put("volume_step null", s -> s.volStep = null);
        bad.put("volume_step zero", s -> s.volStep = d("0"));
        bad.put("digits null", s -> s.digits = null);
        bad.put("point null", s -> s.point = null);
        bad.put("point zero", s -> s.point = d("0"));
        bad.put("bid null", s -> s.bid = null);
        bad.put("ask zero", s -> s.ask = d("0"));
        bad.put("crossed quote", s -> {
            s.bid = d("1.10020");
            s.ask = d("1.10010");
        });
        bad.put("stops_level null", s -> s.stops = null);
        bad.put("base currency blank", s -> s.base = " ");
        bad.put("profit currency null", s -> s.profit = null);

        bad.forEach((name, mutation) -> {
            Fx fx = new Fx().spec(mutation);
            RiskDecision d = run(fx, buy());
            assertThat(d.approved()).as(name).isFalse();
            assertThat(failed(d)).as(name).contains("instrument-spec");
            assertThat(d.volume()).as(name).isNull();
            assertThat(failed(d)).as(name).containsAnyElementsOf(CANNOT_EVALUATE);
        });
    }

    @Test
    void missingSpecForSymbolIsRejected() {
        Fx fx = new Fx();
        fx.omitEurSpec = true;
        RiskDecision d = run(fx, buy());
        assertThat(failed(d)).contains("instrument-spec");
        assertThat(check(d, "instrument-spec").detail()).contains("no spec");
    }

    @Test
    void tickValueFallbackOnlyWhenLossValueIsNullAndIsRecorded() {
        Fx fx = new Fx().spec(s -> s.tickValueLoss = null);
        RiskDecision d = run(fx, buy());
        assertThat(d.approved()).isTrue();
        assertThat(d.volume()).isEqualByComparingTo("0.12");
        assertThat(check(d, "instrument-spec").detail()).contains("validated").contains("trade_tick_value");
    }

    @Test
    void tradeModeMustAllowTheSide() {
        assertThat(failed(run(new Fx().spec(s -> s.mode = "LONGONLY"), sell()))).containsExactly("symbol-trade-mode");
        assertThat(failed(run(new Fx().spec(s -> s.mode = "SHORTONLY"), buy()))).containsExactly("symbol-trade-mode");
        assertThat(failed(run(new Fx().spec(s -> s.mode = "CLOSEONLY"), buy()))).containsExactly("symbol-trade-mode");
        assertThat(failed(run(new Fx().spec(s -> s.mode = "DISABLED"), sell()))).containsExactly("symbol-trade-mode");
        assertThat(failed(run(new Fx().spec(s -> s.mode = null), buy()))).containsExactly("symbol-trade-mode");
        assertThat(run(new Fx().spec(s -> s.mode = "LONGONLY"), buy()).approved()).isTrue();
        assertThat(run(new Fx().spec(s -> s.mode = "SHORTONLY"), sell()).approved()).isTrue();
    }

    // ---- stops --------------------------------------------------------------------------------------------

    @Test
    void stopLossAndTakeProfitAreMandatoryAndPositive() {
        for (TradeIntent i : List.of(
                intent("EURUSD", TradeIntent.Side.BUY, "1.10010", null, "1.10410"),
                intent("EURUSD", TradeIntent.Side.BUY, "1.10010", "1.09810", null),
                intent("EURUSD", TradeIntent.Side.BUY, "1.10010", "0", "1.10410"),
                intent("EURUSD", TradeIntent.Side.SELL, "1.10000", "1.10200", "-1"))) {
            RiskDecision d = run(new Fx(), i);
            assertThat(failed(d)).contains("stops-present");
            assertThat(d.checks()).extracting(RiskDecision.RiskCheck::name)
                    .doesNotContain("stops-side", "position-sizing", "reward-risk");
            assertThat(d.volume()).isNull();
        }
    }

    @Test
    void stopsOnTheWrongSideAreRejected() {
        // BUY: SL must be below bid, TP above ask (strictly); the unsized trade then fails the dependent limits closed
        assertThat(failed(run(new Fx(), intent("EURUSD", TradeIntent.Side.BUY, "1.10010", "1.10100", "1.10410"))))
                .contains("stops-side");
        assertThat(failed(run(new Fx(), intent("EURUSD", TradeIntent.Side.BUY, "1.10010", "1.10000", "1.10410"))))
                .contains("stops-side");
        assertThat(failed(run(new Fx(), intent("EURUSD", TradeIntent.Side.BUY, "1.10010", "1.09810", "1.10005"))))
                .contains("stops-side");
        assertThat(failed(run(new Fx(), intent("EURUSD", TradeIntent.Side.BUY, "1.10010", "1.09810", "1.10010"))))
                .contains("stops-side");
        // SELL mirrored: SL above ask, TP below bid
        assertThat(failed(run(new Fx(), intent("EURUSD", TradeIntent.Side.SELL, "1.10000", "1.09900", "1.09600"))))
                .contains("stops-side");
        assertThat(failed(run(new Fx(), intent("EURUSD", TradeIntent.Side.SELL, "1.10000", "1.10010", "1.09600"))))
                .contains("stops-side");
        assertThat(failed(run(new Fx(), intent("EURUSD", TradeIntent.Side.SELL, "1.10000", "1.10200", "1.10100"))))
                .contains("stops-side");
        // the wrong-side cases all fail closed downstream as well
        assertThat(failed(run(new Fx(), intent("EURUSD", TradeIntent.Side.BUY, "1.10010", "1.10100", "1.10410"))))
                .containsAll(CANNOT_EVALUATE);
    }

    @Test
    void stopsMustRespectStopsLevel() {
        // stops_level 200 points = 0.00200; BUY SL distance from bid is 0.00190
        RiskDecision d = run(new Fx().spec(s -> s.stops = 200), buy());
        assertThat(failed(d)).containsExactly("stops-level");
        assertThat(check(d, "stops-level").detail()).contains("0.002").contains("0.0019");
        // exactly at the minimum is allowed: stops_level 190 = 0.0019
        assertThat(run(new Fx().spec(s -> s.stops = 190), buy()).approved()).isTrue();
    }

    @Test
    void entryMustBeCloseToReference() {
        // |1.10010 - 1.10100| = 0.0009 > 0.25 x 0.0020
        RiskDecision d = run(new Fx(), intent("EURUSD", TradeIntent.Side.BUY, "1.10100", "1.09810", "1.10410"));
        assertThat(failed(d)).containsExactly("entry-deviation");
        // exactly 0.0005 is allowed
        assertThat(run(new Fx(), intent("EURUSD", TradeIntent.Side.BUY, "1.10060", "1.09810", "1.10410")).approved())
                .isTrue();
        // missing reference
        assertThat(failed(run(new Fx(), intent("EURUSD", TradeIntent.Side.BUY, null, "1.09810", "1.10410"))))
                .containsExactly("entry-deviation");
    }

    @Test
    void rewardRiskUsesLiveEntry() {
        RiskDecision d = run(new Fx(), intent("EURUSD", TradeIntent.Side.BUY, "1.10010", "1.09810", "1.10300"));
        assertThat(failed(d)).containsExactly("reward-risk");
        assertThat(d.rewardRisk()).isEqualByComparingTo("1.45");
        // R:R computed from the ask (1.10010), not from the bid: TP 1.10410 gives exactly 2.0
        assertThat(run(new Fx(), buy()).rewardRisk()).isEqualByComparingTo("2.0");
        // SELL uses the bid
        RiskDecision s = run(new Fx(), intent("EURUSD", TradeIntent.Side.SELL, "1.10000", "1.10200", "1.09700"));
        assertThat(failed(s)).containsExactly("reward-risk");
        assertThat(s.rewardRisk()).isEqualByComparingTo("1.5");
    }

    @Test
    void spreadMustBeSmallComparedToTheStop() {
        // ask 1.10030: spread 0.0003, stop distance 0.0022 -> max 0.00022
        Fx fx = new Fx().spec(s -> s.ask = d("1.10030"));
        RiskDecision d = run(fx, intent("EURUSD", TradeIntent.Side.BUY, "1.10030", "1.09810", "1.10470"));
        assertThat(failed(d)).containsExactly("spread");
        // spread 0.0002 <= 0.00021 passes
        Fx ok = new Fx().spec(s -> s.ask = d("1.10020"));
        assertThat(run(ok, intent("EURUSD", TradeIntent.Side.BUY, "1.10020", "1.09810", "1.10440")).approved()).isTrue();
    }

    // ---- session / weekend ------------------------------------------------------------------------------

    @Test
    void defaultBlockedSessionIs2100To2300Utc() {
        assertThat(sessionPassed("2026-12-09T20:59:00Z")).isTrue();
        assertThat(sessionPassed("2026-12-09T21:00:00Z")).isFalse();
        assertThat(sessionPassed("2026-12-09T22:59:59Z")).isFalse();
        assertThat(sessionPassed("2026-12-09T23:00:00Z")).isTrue();
        Fx fx = new Fx();
        fx.now = Instant.parse("2026-12-09T21:30:00Z");
        assertThat(failed(run(fx, buy()))).containsExactly("session");
    }

    private boolean sessionPassed(String time) {
        Fx fx = new Fx();
        fx.now = Instant.parse(time);
        return check(run(fx, buy()), "session").passed();
    }

    @Test
    void sessionWindowCanWrapPastMidnight() {
        DefaultRiskEngine wrap = new DefaultRiskEngine(RiskFixtures.params(List.of("22:00-02:00"), false, List.of()));
        for (Object[] c : new Object[][]{{"2026-12-09T21:59:00Z", true}, {"2026-12-09T22:00:00Z", false},
                {"2026-12-09T23:30:00Z", false}, {"2026-12-09T01:00:00Z", false}, {"2026-12-09T02:00:00Z", true}}) {
            Fx fx = new Fx();
            fx.now = Instant.parse((String) c[0]);
            assertThat(check(wrap.evaluate(buy(), fx.ctx()), "session").passed()).as((String) c[0]).isEqualTo(c[1]);
        }
    }

    @Test
    void weekendIsBlockedFromFriday2100ToSunday2200Utc() {
        DefaultRiskEngine weekend = new DefaultRiskEngine(RiskFixtures.params(List.of(), true, List.of()));
        for (Object[] c : new Object[][]{{"2026-12-11T20:59:00Z", true}, {"2026-12-11T21:00:00Z", false},
                {"2026-12-12T12:00:00Z", false}, {"2026-12-13T21:59:00Z", false}, {"2026-12-13T22:00:00Z", true},
                {"2026-12-14T08:00:00Z", true}}) {
            Fx fx = new Fx();
            fx.now = Instant.parse((String) c[0]);
            RiskDecision d = weekend.evaluate(buy(), fx.ctx());
            assertThat(check(d, "session").passed()).as((String) c[0]).isEqualTo(c[1]);
        }
        // weekend block can be switched off
        DefaultRiskEngine off = new DefaultRiskEngine(RiskFixtures.params(List.of(), false, List.of()));
        Fx sat = new Fx();
        sat.now = Instant.parse("2026-12-12T12:00:00Z");
        assertThat(check(off.evaluate(buy(), sat.ctx()), "session").passed()).isTrue();
    }

    // ---- sizing ---------------------------------------------------------------------------------------------

    @Test
    void usdJpySizingRoundsDown() {
        Fx fx = new Fx();
        fx.others.add(RiskFixtures.usdjpy());
        RiskDecision d = run(fx, intent("USDJPY", TradeIntent.Side.BUY, "150.010", "149.500", "151.030"));
        assertThat(d.approved()).as(d.reasons().toString()).isTrue();
        // 510 ticks x 0.63 = 321.30 per lot; 25 / 321.30 = 0.0778 -> 0.07
        assertThat(d.volume()).isEqualByComparingTo("0.07");
        assertThat(d.riskAmount()).isEqualByComparingTo("22.491");
        assertThat(d.riskPercent()).isEqualByComparingTo("0.2249");
    }

    @Test
    void goldSizing() {
        Fx fx = new Fx();
        fx.others.add(RiskFixtures.xauusd());
        RiskDecision d = run(fx, intent("XAUUSD", TradeIntent.Side.BUY, "2000.30", "1990.30", "2020.30"));
        assertThat(d.approved()).as(d.reasons().toString()).isTrue();
        // 1000 ticks x 1.0 = 1000 per lot; 25 / 1000 = 0.025 -> 0.02
        assertThat(d.volume()).isEqualByComparingTo("0.02");
        assertThat(d.riskAmount()).isEqualByComparingTo("20");
    }

    @Test
    void volumeIsCappedAtVolumeMaxAndTheCapIsRecorded() {
        RiskDecision d = run(new Fx().spec(s -> s.volMax = d("0.10")), buy());
        assertThat(d.approved()).isTrue();
        assertThat(d.volume()).isEqualByComparingTo("0.10");
        assertThat(d.riskAmount()).isEqualByComparingTo("20");
        assertThat(check(d, "position-sizing").detail()).contains("capped at volume_max 0.1");
    }

    @Test
    void volumeBelowMinimumIsRejectedNotRoundedUp() {
        RiskDecision d = run(new Fx().spec(s -> s.volMin = d("0.50")), buy());
        assertThat(failed(d)).containsExactly("position-sizing", "aggregate-open-risk", "currency-exposure", "daily-loss");
        assertThat(d.volume()).isNull();
        assertThat(d.riskAmount()).isNull();
        assertThat(check(d, "position-sizing").detail()).contains("minimum lot 0.5").contains("would risk 100")
                .contains("> risk budget 25").contains("not rounded up");
    }

    /** A minimum lot whose rounded-up risk exceeds the budget is rejected with the explicit reason (never rounded up). */
    @Test
    void minimumLotExceedingTheRiskBudgetIsRejectedExplicitly() {
        // 0.13 lots x 200/lot = 26 > 25: floor(25/200/0.01) = 0.12... use volMin 0.13
        Fx fx = new Fx().spec(s -> s.volMin = d("0.13"));
        RiskDecision d = run(fx, buy());
        assertThat(failed(d)).containsExactly("position-sizing", "aggregate-open-risk", "currency-exposure", "daily-loss");
        assertThat(check(d, "position-sizing").detail())
                .contains("minimum lot 0.13").contains("26").contains("risk budget");
    }

    @Test
    void tinyAccountCannotReachMinimumLot() {
        Fx fx = new Fx();
        fx.account = RiskFixtures.account("100", "100");
        fx.dayStart = d("100");
        RiskDecision d = run(fx, buy());
        assertThat(failed(d)).contains("position-sizing");
        // the unsized new trade makes the downstream limits fail closed (cannot evaluate), never zero
        assertThat(failed(d)).contains("currency-exposure", "daily-loss", "aggregate-open-risk");
        assertThat(check(d, "currency-exposure").detail()).contains("cannot evaluate");
        assertThat(check(d, "daily-loss").detail()).contains("cannot evaluate");
    }

    @Test
    void actualRiskNeverExceedsTargetWhenNotCapped() {
        for (String sl : List.of("1.09810", "1.09700", "1.09950", "1.09500")) {
            BigDecimalPair p = new BigDecimalPair(sl);
            RiskDecision d = run(new Fx(), intent("EURUSD", TradeIntent.Side.BUY, "1.10010", sl, p.tp));
            if (d.volume() != null) {
                assertThat(d.riskAmount()).as(sl).isLessThanOrEqualTo(d("25"));
            }
        }
    }

    /** TP at exactly 2R from the ask for a given stop. */
    private static final class BigDecimalPair {
        final String tp;

        BigDecimalPair(String sl) {
            java.math.BigDecimal dist = d("1.10010").subtract(d(sl));
            this.tp = d("1.10010").add(dist.multiply(d("2"))).toPlainString();
        }
    }

    // ---- open positions and limits ---------------------------------------------------------------------

    private Fx withGbp() {
        Fx fx = new Fx();
        fx.others.add(RiskFixtures.gbpusd());
        return fx;
    }

    @Test
    void maxOpenPositionsLimit() {
        Fx fx = withGbp();
        for (int i = 1; i <= 3; i++) {
            fx.positions.add(position(i, "GBPUSD", "BUY", "0.01", "1.30000", "1.29980", "0", "0"));
        }
        RiskDecision d = run(fx, buy());
        assertThat(failed(d)).containsExactly("position-count");
        assertThat(check(d, "position-count").detail()).contains("open=3").contains("max=3");
        // two open is fine
        fx.positions.remove(2);
        assertThat(run(fx, buy()).approved()).isTrue();
    }

    @Test
    void maxPositionsPerInstrumentLimit() {
        Fx fx = new Fx();
        fx.positions.add(position(1, "EURUSD", "BUY", "0.01", "1.10000", "1.09980", "0", "0"));
        assertThat(failed(run(fx, buy()))).containsExactly("instrument-count");
    }

    @Test
    void openPositionWithoutStopLossRejects() {
        Fx fx = withGbp();
        fx.positions.add(position(7, "GBPUSD", "BUY", "0.01", "1.30000", null, "0", "0"));
        RiskDecision d = run(fx, buy());
        assertThat(failed(d)).containsExactly("open-position-stops", "aggregate-open-risk", "currency-exposure");
        assertThat(check(d, "open-position-stops").detail()).contains("GBPUSD#7");
        assertThat(check(d, "currency-exposure").detail()).contains("cannot evaluate").contains("UNKNOWN");
    }

    @Test
    void openPositionWithUnknownSpecCannotBeValued() {
        Fx fx = new Fx();
        fx.positions.add(position(8, "GBPUSD", "BUY", "0.01", "1.30000", "1.29800", "0", "0"));
        assertThat(failed(run(fx, buy()))).containsExactly("aggregate-open-risk", "currency-exposure");
    }

    @Test
    void aggregateOpenRiskLimit() {
        Fx fx = withGbp();
        // 0.30 lots x 200 ticks x 1.0 = 60; + new 24 = 84 > 75 (0.75% of 10000); USD leg is also over 50
        fx.positions.add(position(1, "GBPUSD", "BUY", "0.30", "1.30000", "1.29800", "0", "0"));
        RiskDecision d = run(fx, buy());
        assertThat(failed(d)).containsExactly("aggregate-open-risk", "currency-exposure");
        assertThat(check(d, "aggregate-open-risk").detail()).contains("existing=60").contains("new=24").contains("total=84");
    }

    @Test
    void currencyExposureLimitCountsBothLegsDirectionAware() {
        Fx fx = withGbp();
        // aggregate 54 <= 75, but the shared SHORT USD leg 30 + 24 = 54 > 50
        fx.positions.add(position(1, "GBPUSD", "BUY", "0.15", "1.30000", "1.29800", "0", "0"));
        RiskDecision d = run(fx, buy());
        assertThat(failed(d)).containsExactly("currency-exposure");
        assertThat(check(d, "currency-exposure").detail()).contains("USD SHORT: existing same-direction risk=30")
                .contains("= 54 > 50").contains("not netted").contains("net notional");
    }

    /** An existing SELL of the profit currency does not net against the new BUY's SHORT USD leg. */
    @Test
    void oppositeDirectionLegsGetNoNettingCredit() {
        Fx fx = withGbp();
        // a GBPUSD SELL is SHORT GBP / LONG USD: 30 LONG USD existing
        fx.positions.add(position(1, "GBPUSD", "SELL", "0.15", "1.30000", "1.30200", "0", "0"));
        // the new EURUSD BUY is SHORT USD 24: same-direction SHORT USD = 0, so it passes the USD leg
        RiskDecision d = run(fx, buy());
        assertThat(d.approved()).as(d.reasons().toString()).isTrue();
        assertThat(check(d, "currency-exposure").detail()).contains("USD SHORT: existing same-direction risk=0").contains("24 <= 50");
    }

    @Test
    void stopBeyondEntryInProfitCountsAsZeroRisk() {
        Fx fx = withGbp();
        fx.positions.add(position(1, "GBPUSD", "BUY", "5", "1.30000", "1.30100", "0", "0"));
        fx.positions.add(position(2, "GBPUSD", "SELL", "5", "1.30000", "1.29900", "0", "0"));
        RiskDecision d = run(fx, buy());
        assertThat(d.approved()).as(d.reasons().toString()).isTrue();
        assertThat(check(d, "aggregate-open-risk").detail()).contains("existing=0");
    }

    @Test
    void shortPositionRiskUsesStopAboveEntry() {
        Fx fx = withGbp();
        fx.positions.add(position(1, "GBPUSD", "SELL", "0.15", "1.30000", "1.30200", "0", "0"));
        assertThat(check(run(fx, buy()), "aggregate-open-risk").detail()).contains("existing=30");
    }

    // ---- daily loss -------------------------------------------------------------------------------------------

    @Test
    void dailyLossLimitIncludesNewTradeRisk() {
        Fx fx = new Fx();
        fx.realized = d("-90");
        RiskDecision d = run(fx, buy());
        assertThat(failed(d)).containsExactly("daily-loss");
        assertThat(check(d, "daily-loss").detail()).contains("loss=90").contains("= 114").contains("limit=100");
    }

    @Test
    void dailyLossBoundaries() {
        Fx at = new Fx();
        at.realized = d("-76");   // 76 + 24 = 100 <= 100
        assertThat(run(at, buy()).approved()).isTrue();
        Fx over = new Fx();
        over.realized = d("-77"); // 101 > 100
        assertThat(failed(run(over, buy()))).containsExactly("daily-loss");
        Fx reached = new Fx();
        reached.realized = d("-100"); // limit already reached
        assertThat(failed(run(reached, buy()))).containsExactly("daily-loss");
    }

    @Test
    void dailyLossCountsFloatingPnlAndSwapOfOpenPositions() {
        Fx fx = withGbp();
        fx.positions.add(position(1, "GBPUSD", "BUY", "0.01", "1.30000", "1.29980", "-80", "-5"));
        fx.realized = d("-10");
        RiskDecision d = run(fx, buy());
        assertThat(failed(d)).containsExactly("daily-loss");
        assertThat(check(d, "daily-loss").detail()).contains("floating (profit+swap)=-85").contains("loss=95");
    }

    @Test
    void profitsDoNotCreateLossAndNeverIncreaseTheAllowance() {
        Fx fx = withGbp();
        fx.positions.add(position(1, "GBPUSD", "BUY", "0.01", "1.30000", "1.29980", "-20", "0"));
        fx.realized = d("50");
        RiskDecision d = run(fx, buy());
        assertThat(d.approved()).isTrue();
        assertThat(check(d, "daily-loss").detail()).contains("loss=0");
    }

    @Test
    void missingDayStartInformationRejects() {
        Fx fx = new Fx();
        fx.dayStart = null;
        assertThat(failed(run(fx, buy()))).containsExactly("daily-loss");
        Fx fx2 = new Fx();
        fx2.realized = null;
        assertThat(failed(run(fx2, buy()))).containsExactly("daily-loss");
    }

    // ---- drawdown --------------------------------------------------------------------------------------------

    @Test
    void floatingDrawdownVersusBalance() {
        Fx over = new Fx();
        over.account = RiskFixtures.account("10000", "9700");
        assertThat(failed(run(over, buy()))).containsExactly("floating-drawdown");
        Fx exact = new Fx();
        exact.account = RiskFixtures.account("10000", "9800");
        assertThat(run(exact, buy()).approved()).isTrue();
    }

    @Test
    void peakDrawdownVersusPeakEquity() {
        Fx over = new Fx();
        over.account = RiskFixtures.account("10000", "9900");
        over.peak = d("10500");   // 5.714 %
        RiskDecision d = run(over, buy());
        assertThat(failed(d)).containsExactly("peak-drawdown");
        Fx ok = new Fx();
        ok.account = RiskFixtures.account("10000", "9900");
        ok.peak = d("10400");     // 4.808 %
        assertThat(run(ok, buy()).approved()).isTrue();
    }

    @Test
    void unknownPeakIsRecordedNotGuessed() {
        RiskDecision d = run(new Fx(), buy());
        assertThat(check(d, "peak-drawdown").passed()).isTrue();
        assertThat(check(d, "peak-drawdown").detail()).contains("unknown");
    }

    // ---- misc ---------------------------------------------------------------------------------------------------

    @Test
    void rejectionListsEveryFailedEvaluableCheck() {
        Fx fx = new Fx();
        fx.kill = true;
        fx.realized = d("-95");
        RiskDecision d = run(fx, intent("EURUSD", TradeIntent.Side.BUY, "1.10010", "1.09810", "1.10300"));
        assertThat(failed(d)).containsExactly("kill-switch", "reward-risk", "daily-loss");
        assertThat(d.reasons()).hasSize(3);
    }

    /** When sizing itself fails, every dependent limit fails closed instead of counting the new risk as zero. */
    @Test
    void unsizedTradeFailsTheDependentLimitsClosed() {
        Fx fx = new Fx().spec(s -> s.volMin = d("0.50"));
        RiskDecision d = run(fx, buy());
        assertThat(failed(d)).containsExactly("position-sizing", "aggregate-open-risk", "currency-exposure", "daily-loss");
        assertThat(check(d, "aggregate-open-risk").detail()).contains("UNKNOWN").contains("not sized");
        assertThat(check(d, "currency-exposure").detail()).contains("cannot evaluate");
        assertThat(check(d, "daily-loss").detail()).contains("cannot evaluate the new trade");
    }

    @Test
    void contextIsNotRequiredToBeMutableAndEngineDoesNotModifyIt() {
        RiskContext ctx = new Fx().ctx();
        engine.evaluate(buy(), ctx);
        assertThat(ctx).isEqualTo(new Fx().ctx());
    }
}
