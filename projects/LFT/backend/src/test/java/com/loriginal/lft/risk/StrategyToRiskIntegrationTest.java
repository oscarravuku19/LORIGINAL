package com.loriginal.lft.risk;

import com.loriginal.lft.risk.api.RiskDecision;
import com.loriginal.lft.risk.api.TradeIntent;
import com.loriginal.lft.strategies.StrategyFixtures;
import com.loriginal.lft.strategies.StrategyFixtures.H1;
import com.loriginal.lft.strategies.engine.MarketSnapshot;
import com.loriginal.lft.strategies.engine.StrategyDecision;
import com.loriginal.lft.strategies.engine.StrategyInput;
import com.loriginal.lft.strategies.trendpullback.TrendPullbackParameters;
import com.loriginal.lft.strategies.trendpullback.TrendPullbackStrategy;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Strategy Engine V1 → TradeIntents → TradeIntentPreparer → DefaultRiskEngine, on SYNTHETIC fixtures.
 * Documents the fix of the former integration finding: the strategy targets 2.0 R from the bar close, and the
 * preparer now rebuilds the take-profit from the live ask/bid, so a spread no longer pushes R:R below the minimum;
 * a quote that moved too far is rejected instead of being re-anchored.
 */
class StrategyToRiskIntegrationTest {

    private final DefaultRiskEngine engine = new DefaultRiskEngine(RiskParameters.defaults());
    private final TradeIntentPreparer preparer = new TradeIntentPreparer(RiskParameters.defaults());

    private StrategyDecision buyCandidate() {
        StrategyDecision d = new TrendPullbackStrategy(TrendPullbackParameters.defaults()).evaluate(new StrategyInput("EURUSD",
                Map.<String, MarketSnapshot>of("H4", StrategyFixtures.h4(true, "1.10500"), "H1", H1.buy().snapshot()), StrategyFixtures.NOW));
        assertThat(d.status()).isEqualTo(StrategyDecision.Status.CANDIDATE);
        return d;
    }

    @Test
    void candidateBecomesAnIntentWithTheStrategyLevelsAndHints() {
        TradeIntent i = TradeIntents.fromCandidate(buyCandidate(), "cand-1");
        assertThat(i.side()).isEqualTo(TradeIntent.Side.BUY);
        assertThat(i.entryReference()).isEqualByComparingTo("1.10250");
        assertThat(i.stopLoss()).isEqualByComparingTo("1.09985");
        assertThat(i.takeProfit()).isEqualByComparingTo("1.10780");
        assertThat(i.rewardRiskTarget()).isEqualByComparingTo("2.0");
        assertThat(i.maxStopDistance()).isEqualByComparingTo("0.003");    // 3.0 ATR x 0.00100
    }

    @Test
    void approvedWhenTheLiveAskEqualsTheReferenceAndSizedFromEquity() {
        TradeIntent i = TradeIntents.fromCandidate(buyCandidate(), "cand-1");
        RiskFixtures.Fx fx = new RiskFixtures.Fx().spec(s -> { s.bid = RiskFixtures.d("1.10250"); s.ask = RiskFixtures.d("1.10250"); });
        RiskDecision d = engine.evaluate(withNow(i), fx.ctx());
        assertThat(RiskFixtures.failed(d)).isEmpty();
        assertThat(d.approved()).isTrue();
        // 0.25 % of 10 000 = 25 USD; 265 ticks x 1 USD = 265 USD per lot -> 0.0943 -> rounded DOWN to 0.09
        assertThat(d.volume()).isEqualByComparingTo("0.09");
        assertThat(d.stopLoss()).isEqualByComparingTo("1.09985");
        assertThat(d.takeProfit()).isEqualByComparingTo("1.10780");
        assertThat(d.entryPrice()).isEqualByComparingTo("1.10250");
    }

    @Test
    void spreadNoLongerBreaksTheMinimumRRBecauseTpIsBuiltFromTheLiveEntry() {
        TradeIntent i = withNow(TradeIntents.fromCandidate(buyCandidate(), "cand-1"));
        RiskFixtures.Fx fx = new RiskFixtures.Fx().spec(s -> { s.bid = RiskFixtures.d("1.10250"); s.ask = RiskFixtures.d("1.10252"); });
        TradeIntentPreparer.Preparation prep = preparer.prepare(i, fx.eur.build());
        assertThat(prep.ready()).as(prep.check().detail()).isTrue();
        // entry = ask; stop distance 0.00267; TP = ask + 2 x 0.00267 = 1.10786
        assertThat(prep.entry()).isEqualByComparingTo("1.10252");
        assertThat(prep.intent().takeProfit()).isEqualByComparingTo("1.10786");
        RiskDecision d = engine.evaluate(prep.intent(), fx.ctx());
        assertThat(d.approved()).as(d.reasons().toString()).isTrue();
        assertThat(RiskFixtures.failed(d)).doesNotContain("reward-risk");
        assertThat(d.takeProfit()).isEqualByComparingTo("1.10786");
        assertThat(d.volume()).isEqualByComparingTo("0.09");
    }

    @Test
    void aQuoteThatMovedTooFarIsRejectedNotRescued() {
        TradeIntent i = withNow(TradeIntents.fromCandidate(buyCandidate(), "cand-1"));
        RiskFixtures.Fx fx = new RiskFixtures.Fx().spec(s -> { s.bid = RiskFixtures.d("1.10350"); s.ask = RiskFixtures.d("1.10352"); });
        TradeIntentPreparer.Preparation prep = preparer.prepare(i, fx.eur.build());
        assertThat(prep.ready()).isFalse();
        assertThat(prep.check().detail()).contains("entry deviation").contains("not re-anchored");
    }

    @Test
    void preparerOutputStillNeedsTheIndependentEngineApproval() {
        TradeIntent i = withNow(TradeIntents.fromCandidate(buyCandidate(), "cand-1"));
        RiskFixtures.Fx fx = new RiskFixtures.Fx().spec(s -> { s.bid = RiskFixtures.d("1.10250"); s.ask = RiskFixtures.d("1.10250"); });
        fx.kill = true;    // the engine still has its own kill-switch check
        TradeIntentPreparer.Preparation prep = preparer.prepare(i, fx.eur.build());
        assertThat(prep.ready()).isTrue();
        RiskDecision d = engine.evaluate(prep.intent(), fx.ctx());
        assertThat(d.approved()).isFalse();
        assertThat(RiskFixtures.failed(d)).contains("kill-switch");
    }

    /** Fixture candles are from 2026-12-07; evaluate at the risk fixture time (Wednesday, open session). */
    private static TradeIntent withNow(TradeIntent i) {
        return new TradeIntent(i.strategyId(), i.strategyVersion(), i.candidateRef(), i.symbol(), i.side(), i.entryReference(),
                i.stopLoss(), i.takeProfit(), RiskFixtures.NOW.minusSeconds(60), i.rewardRiskTarget(), i.maxStopDistance());
    }
}
