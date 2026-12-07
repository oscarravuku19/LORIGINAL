package com.loriginal.lft.risk;

import com.loriginal.lft.broker.SymbolSpec;
import com.loriginal.lft.risk.api.RiskDecision.RiskCheck;
import com.loriginal.lft.risk.api.TradeIntent;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static com.loriginal.lft.risk.RiskFixtures.NOW;
import static com.loriginal.lft.risk.RiskFixtures.d;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Requirement A: quote-aware trade preparation on SYNTHETIC quotes. Entry = ask (BUY) / bid (SELL), TP from the live
 * entry and max(strategy RR, min RR), tick rounding never below the minimum, no re-anchoring of moved quotes.
 */
class TradeIntentPreparerTest {

    private final TradeIntentPreparer preparer = new TradeIntentPreparer(RiskParameters.defaults());

    private static TradeIntent raw(TradeIntent.Side side, String ref, String sl, String rr, String maxStop) {
        return new TradeIntent("trend-pullback-v1", "1.1.0", "cand-1", "EURUSD", side, d(ref), d(sl), d("1.10500"),
                NOW.minusSeconds(60), rr == null ? null : d(rr), maxStop == null ? null : d(maxStop));
    }

    /** EURUSD quote: bid 1.10000 / ask 1.10010, tick 0.00001. Null arguments are allowed. */
    private static SymbolSpec quote(String bid, String ask) {
        return RiskFixtures.eurusd().with(s -> {
            if (bid != null) s.bid = d(bid);
            if (ask != null) s.ask = d(ask);
        }).build();
    }

    @Test
    void buyTakesTheAskAndBuildsTpFromIt() {
        TradeIntentPreparer.Preparation p = preparer.prepare(raw(TradeIntent.Side.BUY, "1.10010", "1.09810", "2.0", "0.00210"),
                quote("1.10000", "1.10010"));
        assertThat(p.ready()).as(p.check().detail()).isTrue();
        assertThat(p.entry()).isEqualByComparingTo("1.10010");                    // ask
        assertThat(p.intent().stopLoss()).isEqualByComparingTo("1.09810");
        assertThat(p.intent().takeProfit()).isEqualByComparingTo("1.10410");    // 1.10010 + 2 x 0.00200
        assertThat(p.rewardRisk()).isEqualByComparingTo("2.0000");
        assertThat(p.targetRewardRisk()).isEqualByComparingTo("2.0");
    }

    @Test
    void sellTakesTheBidAndBuildsTpFromIt() {
        TradeIntentPreparer.Preparation p = preparer.prepare(raw(TradeIntent.Side.SELL, "1.10000", "1.10200", "2.0", "0.00210"),
                quote("1.10000", "1.10010"));
        assertThat(p.ready()).as(p.check().detail()).isTrue();
        assertThat(p.entry()).isEqualByComparingTo("1.10000");                   // bid
        assertThat(p.intent().stopLoss()).isEqualByComparingTo("1.10200");
        assertThat(p.intent().takeProfit()).isEqualByComparingTo("1.09600");     // 1.10000 - 2 x 0.00200
    }

    @Test
    void spreadWidensTheBuyStopDistanceAndKeepsTheMinimumRR() {
        // BUY: stop is measured from the ASK, so the spread makes the stop distance larger, not smaller
        TradeIntentPreparer.Preparation p = preparer.prepare(raw(TradeIntent.Side.BUY, "1.10005", "1.09810", "2.0", "0.00220"),
                quote("1.10000", "1.10020"));
        assertThat(p.ready()).as(p.check().detail()).isTrue();
        assertThat(p.stopDistance()).isEqualByComparingTo("0.00210");
        assertThat(p.intent().takeProfit()).isEqualByComparingTo("1.10440");    // 1.10020 + 2 x 0.00210
    }

    @Test
    void tickRoundingNeverPushesRRBelowTheMinimum() {
        // k = 1.05 would give TP 1.10010 + 0.00210 = 1.10220 exactly; use 1.049 so raw TP rounds away from entry
        TradeIntentPreparer.Preparation p = preparer.prepare(raw(TradeIntent.Side.BUY, "1.10010", "1.09810", "1.5", "0.00210"),
                quote("1.10000", "1.10010"));
        assertThat(p.ready()).as(p.check().detail()).isTrue();
        assertThat(p.rewardRisk()).isGreaterThanOrEqualTo(RiskParameters.defaults().minRewardRisk());
        assertThat(p.rewardRisk()).isGreaterThanOrEqualTo(new BigDecimal("1.4999"));
    }

    @Test
    void strategyRRBelowTheRiskMinimumUsesTheMinimum() {
        TradeIntentPreparer.Preparation p = preparer.prepare(raw(TradeIntent.Side.BUY, "1.10010", "1.09810", "1.2", "0.00210"),
                quote("1.10000", "1.10010"));
        assertThat(p.ready()).as(p.check().detail()).isTrue();
        assertThat(p.targetRewardRisk()).isEqualByComparingTo(RiskParameters.defaults().minRewardRisk());
        assertThat(p.rewardRisk()).isEqualByComparingTo("2.0000");
    }

    @Test
    void missingStrategyRRFallsBackToTheRiskMinimum() {
        TradeIntentPreparer.Preparation p = preparer.prepare(raw(TradeIntent.Side.BUY, "1.10010", "1.09810", null, "0.00210"),
                quote("1.10000", "1.10010"));
        assertThat(p.ready()).as(p.check().detail()).isTrue();
        assertThat(p.rewardRisk()).isEqualByComparingTo("2.0000");
    }

    @Test
    void movedQuoteIsRejectedNotRescued() {
        // reference 1.10010 but the ask jumped to 1.10250: deviation 0.00240 > 0.5 x 0.00200
        TradeIntentPreparer.Preparation p = preparer.prepare(raw(TradeIntent.Side.BUY, "1.10010", "1.09810", "2.0", "0.00450"),
                quote("1.10240", "1.10250"));
        assertThat(p.ready()).isFalse();
        assertThat(p.check().detail()).contains("entry deviation");
        assertThat(p.check().detail()).contains("not re-anchored");
        assertThat(p.intent()).isNull();
    }

    @Test
    void liveStopWiderThanTheStrategyMaximumIsRejected() {
        TradeIntentPreparer.Preparation p = preparer.prepare(raw(TradeIntent.Side.BUY, "1.10010", "1.09700", "2.0", "0.00210"),
                quote("1.10000", "1.10010"));
        assertThat(p.ready()).isFalse();
        assertThat(p.check().detail()).contains("exceeds the strategy maximum");
    }

    @Test
    void missingMaxStopIsRejectedNotGuessed() {
        TradeIntentPreparer.Preparation p = preparer.prepare(raw(TradeIntent.Side.BUY, "1.10010", "1.09810", "2.0", null),
                quote("1.10000", "1.10010"));
        assertThat(p.ready()).isFalse();
        assertThat(p.check().detail()).contains("maximum stop distance not supplied");
    }

    @Test
    void invalidQuotesAreRejected() {
        List<SymbolSpec> bad = List.of(
                RiskFixtures.eurusd().with(s -> s.bid = null).build(),
                RiskFixtures.eurusd().with(s -> s.ask = null).build(),
                RiskFixtures.eurusd().with(s -> s.bid = d("0")).build(),
                quote("1.10010", "1.10000"),                      // crossed
                RiskFixtures.eurusd().with(s -> s.tickSize = null).build());
        for (SymbolSpec badSpec : bad) {
            TradeIntentPreparer.Preparation p = preparer.prepare(raw(TradeIntent.Side.BUY, "1.10010", "1.09810", "2.0", "0.00210"), badSpec);
            assertThat(p.ready()).as(String.valueOf(badSpec)).isFalse();
            assertThat(p.check().passed()).isFalse();
        }
    }

    @Test
    void stopOnTheWrongSideOfTheQuoteIsRejected() {
        // BUY stop above the bid
        TradeIntentPreparer.Preparation p = preparer.prepare(raw(TradeIntent.Side.BUY, "1.10010", "1.10100", "2.0", "0.00210"),
                quote("1.10000", "1.10010"));
        assertThat(p.ready()).isFalse();
        assertThat(p.check().detail()).contains("protective side");
    }

    @Test
    void staleOrUnknownQuoteTimeIsRejectedWhenAnAgeLimitIsGiven() {
        TradeIntent raw = raw(TradeIntent.Side.BUY, "1.10010", "1.09810", "2.0", "0.00210");
        SymbolSpec spec = RiskFixtures.eurusd().build();
        Instant fresh = NOW.minusSeconds(5);
        assertThat(preparer.prepare(raw, spec, fresh, NOW, Duration.ofSeconds(120)).ready()).isTrue();
        assertThat(preparer.prepare(raw, spec, null, NOW, Duration.ofSeconds(120)).ready()).isFalse();
        assertThat(preparer.prepare(raw, spec, NOW.minusSeconds(300), NOW, Duration.ofSeconds(120)).ready()).isFalse();
        // without the limit an unknown quote time is accepted (backtest)
        assertThat(preparer.prepare(raw, spec, null, NOW, null).ready()).isTrue();
    }

    @Test
    void theCheckIsRecordedForAudit() {
        TradeIntentPreparer.Preparation ok = preparer.prepare(raw(TradeIntent.Side.BUY, "1.10010", "1.09810", "2.0", "0.00210"),
                quote("1.10000", "1.10010"));
        RiskCheck c = ok.check();
        assertThat(c.name()).isEqualTo("trade-preparation");
        assertThat(c.passed()).isTrue();
        assertThat(c.detail()).contains("(ask)").contains("k=max");
    }
}
