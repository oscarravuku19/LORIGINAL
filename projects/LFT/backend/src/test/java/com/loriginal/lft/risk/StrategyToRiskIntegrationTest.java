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
 * Strategy Engine V1 → TradeIntent → DefaultRiskEngine, on SYNTHETIC fixtures.
 * Documents the integration finding: the strategy targets exactly 2.0 R from the bar close, while the risk
 * engine measures R:R from the live ask/bid, so any spread pushes R:R below the 2.0 minimum.
 */
class StrategyToRiskIntegrationTest {

    private final DefaultRiskEngine engine = new DefaultRiskEngine(RiskParameters.defaults());

    private StrategyDecision buyCandidate() {
        StrategyDecision d = new TrendPullbackStrategy(TrendPullbackParameters.defaults()).evaluate(new StrategyInput("EURUSD",
                Map.<String, MarketSnapshot>of("H4", StrategyFixtures.h4(true, "1.10500"), "H1", H1.buy().snapshot()), StrategyFixtures.NOW));
        assertThat(d.status()).isEqualTo(StrategyDecision.Status.CANDIDATE);
        return d;
    }

    @Test
    void candidateBecomesAnIntentWithTheStrategyLevels() {
        TradeIntent i = TradeIntents.fromCandidate(buyCandidate(), "cand-1");
        assertThat(i.side()).isEqualTo(TradeIntent.Side.BUY);
        assertThat(i.entryReference()).isEqualByComparingTo("1.10250");
        assertThat(i.stopLoss()).isEqualByComparingTo("1.09985");
        assertThat(i.takeProfit()).isEqualByComparingTo("1.10780");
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
    }

    @Test
    void anySpreadPushesTheStrategysExactTwoRBelowTheMinimum() {
        TradeIntent i = TradeIntents.fromCandidate(buyCandidate(), "cand-1");
        RiskFixtures.Fx fx = new RiskFixtures.Fx().spec(s -> { s.bid = RiskFixtures.d("1.10250"); s.ask = RiskFixtures.d("1.10252"); });
        RiskDecision d = engine.evaluate(withNow(i), fx.ctx());
        assertThat(d.approved()).isFalse();
        assertThat(RiskFixtures.failed(d)).contains("reward-risk");
    }

    /** Fixture candles are from 2026-12-07; evaluate at the risk fixture time (Wednesday, open session). */
    private static TradeIntent withNow(TradeIntent i) {
        return new TradeIntent(i.strategyId(), i.strategyVersion(), i.candidateRef(), i.symbol(), i.side(), i.entryReference(),
                i.stopLoss(), i.takeProfit(), RiskFixtures.NOW.minusSeconds(60));
    }
}
