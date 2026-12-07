package com.loriginal.lft.strategies.lifecycle;

import com.loriginal.lft.risk.api.KillSwitch;
import com.loriginal.lft.risk.api.RiskDecision;
import com.loriginal.lft.risk.api.TradeIntent;
import com.loriginal.lft.strategies.StrategyFixtures;
import com.loriginal.lft.strategies.StrategyFixtures.H1;
import com.loriginal.lft.strategies.engine.MarketSnapshot;
import com.loriginal.lft.strategies.engine.StrategyDecision;
import com.loriginal.lft.strategies.engine.StrategyInput;
import com.loriginal.lft.strategies.trendpullback.TrendPullbackParameters;
import com.loriginal.lft.strategies.trendpullback.TrendPullbackStrategy;
import com.loriginal.lft.market.service.MarketDataClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Lifecycle, risk-decision and execution-audit persistence on lft_test (V10 applied from db/migration-test).
 * Runs ONLY when LFT_TEST_DB_URL is exactly the lft_test URL. Each test is rolled back. SYNTHETIC candle
 * fixtures; RiskGateway and the market-data client are mocks: no broker, no orders.
 */
@EnabledIfEnvironmentVariable(named = "LFT_TEST_DB_URL", matches = "jdbc:postgresql://localhost:5432/lft_test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.datasource.url=jdbc:postgresql://localhost:5432/lft_test",
        "spring.flyway.locations=classpath:db/migration,classpath:db/migration-test"})
@Transactional
class LifecycleDatabaseIntegrationTest {

    @Autowired private CandidateLifecycleService lifecycle;
    @Autowired private KillSwitch killSwitch;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private com.loriginal.lft.risk.LiveRiskGateway riskGateway; // the only RiskGateway bean
    @MockitoBean private MarketDataClient marketDataClient;

    /** A real strategy CANDIDATE from the synthetic BUY fixture; the signal bar is moved to "now" so it is not expired. */
    private StrategyDecision candidate() {
        StrategyDecision d = new TrendPullbackStrategy(TrendPullbackParameters.defaults()).evaluate(new StrategyInput("EURUSD",
                Map.<String, MarketSnapshot>of("H4", StrategyFixtures.h4(true, "1.10500"), "H1", H1.buy().snapshot()), StrategyFixtures.NOW));
        assertThat(d.status()).isEqualTo(StrategyDecision.Status.CANDIDATE);
        Instant close = Instant.now().minusSeconds(60).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        StrategyDecision.CandleRef h1 = d.candles().get("H1");
        Map<String, StrategyDecision.CandleRef> candles = new java.util.LinkedHashMap<>(d.candles());
        candles.put("H1", new StrategyDecision.CandleRef(close.minusSeconds(3600), close, h1.serverTimeRaw(), h1.open(), h1.high(), h1.low(), h1.close()));
        return new StrategyDecision(d.strategyId(), d.strategyVersion(), "TESTSYM", d.signalTimeframe(), d.status(), d.direction(),
                d.trend(), d.entryReference(), d.stopLoss(), d.takeProfit(), d.riskReward(), d.indicators(), candles, d.dataQuality(),
                d.checks(), d.reasons(), d.evaluatedAt());
    }

    private static RiskDecision approved() {
        return new RiskDecision(RiskDecision.Outcome.APPROVED, "TESTSYM", TradeIntent.Side.BUY, new BigDecimal("0.94"),
                new BigDecimal("249.10"), new BigDecimal("0.2491"), new BigDecimal("2.00"), "USD",
                List.of(new RiskDecision.RiskCheck("position-sizing", true, "0.94 lots")), List.of("All checks passed"),
                Map.of("riskPerTradePercent", 0.25), Instant.now());
    }

    @Test
    void v10IsAppliedOnTheTestDatabaseOnly() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("lft_test");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM accounts.flyway_schema_history WHERE version = '10' AND success", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void candidateIsCreatedOnceRiskApprovedAndFullyAudited() {
        StrategyDecision d = candidate();
        Optional<TradeCandidate> c = lifecycle.create(d, Map.of("p", 1), null);
        assertThat(c).isPresent();
        assertThat(lifecycle.create(d, Map.of("p", 1), null)).isEmpty(); // same signal bar -> duplicate ignored

        when(riskGateway.evaluate(any())).thenReturn(approved());
        TradeCandidate after = lifecycle.evaluateRisk(c.get().id());
        assertThat(after.state()).isEqualTo(CandidateState.RISK_APPROVED);
        assertThat(after.entryReference()).isEqualByComparingTo("1.10250");

        List<Map<String, Object>> events = lifecycle.repository().events(after.id());
        assertThat(events).extracting(e -> e.get("toState")).containsExactly("CREATED", "RISK_APPROVED");
        assertThat(lifecycle.repository().riskDecisions(after.id(), null, 10)).singleElement()
                .satisfies(r -> assertThat(r.get("outcome")).isEqualTo("APPROVED"));
        assertThat(jdbc.queryForObject("SELECT strategy_decision->>'strategyId' FROM strategies.trade_candidates WHERE id = ?",
                String.class, after.id())).isEqualTo("trend-pullback-v1");
    }

    @Test
    void eventsAreImmutable() {
        TradeCandidate c = lifecycle.create(candidate(), Map.of(), null).orElseThrow();
        assertThatThrownBy(() -> jdbc.update("UPDATE strategies.candidate_events SET reason = 'x' WHERE candidate_id = ?", c.id()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
    }

    @Test
    void cancelAndIllegalTransitionsAreEnforced() {
        TradeCandidate c = lifecycle.create(candidate(), Map.of(), null).orElseThrow();
        assertThat(lifecycle.cancel(c.id(), "operator test", "it").state()).isEqualTo(CandidateState.CANCELLED);
        assertThatThrownBy(() -> lifecycle.cancel(c.id(), "again", "it")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> lifecycle.evaluateRisk(c.id())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void supersededCandidatesExpire() {
        TradeCandidate c = lifecycle.create(candidate(), Map.of(), null).orElseThrow();
        jdbc.update("UPDATE strategies.trade_candidates SET expires_at = now() - interval '1 second' WHERE id = ?", c.id());
        assertThat(lifecycle.expireDue()).isGreaterThanOrEqualTo(1);
        assertThat(lifecycle.require(c.id()).state()).isEqualTo(CandidateState.EXPIRED);
    }

    @Test
    void executionRequestsAreIdempotentPerClientOrderId() {
        TradeCandidate c = lifecycle.create(candidate(), Map.of(), null).orElseThrow();
        UUID decision = lifecycle.repository().insertRiskDecision(c.id(), "PRE_EXECUTION", approved(), Instant.now());
        CandidateRepository r = lifecycle.repository();
        assertThat(r.insertExecutionRequest(UUID.randomUUID(), c.id(), decision, c.clientOrderId(), "TESTSYM", TradeIntent.Side.BUY,
                new BigDecimal("0.94"), c.stopLoss(), c.takeProfit(), Map.of("test", true), "it", Instant.now())).isTrue();
        assertThat(r.insertExecutionRequest(UUID.randomUUID(), c.id(), decision, c.clientOrderId(), "TESTSYM", TradeIntent.Side.BUY,
                new BigDecimal("0.94"), c.stopLoss(), c.takeProfit(), Map.of("test", true), "it", Instant.now())).isFalse();
    }

    @Test
    void stateSurvivesAFreshServiceInstance() {
        // restart/recovery: a new service instance over the same database sees the persisted state.
        TradeCandidate c = lifecycle.create(candidate(), Map.of(), null).orElseThrow();
        CandidateLifecycleService fresh = new CandidateLifecycleService(lifecycle.repository(), riskGateway, java.time.Clock.systemUTC());
        assertThat(fresh.require(c.id()).state()).isEqualTo(CandidateState.CREATED);
        assertThat(fresh.list(CandidateState.CREATED, 500)).extracting(TradeCandidate::id).contains(c.id());
    }

    @Test
    void killSwitchStartsEngagedAndIsAppendOnly() {
        assertThat(killSwitch.state().engaged()).isTrue();
        KillSwitch.State released = killSwitch.release("integration test (rolled back)", "it");
        assertThat(released.engaged()).isFalse();
        assertThat(killSwitch.engage("integration test (rolled back)", "it").engaged()).isTrue();
        assertThatThrownBy(() -> jdbc.update("DELETE FROM risk.kill_switch_events")).isInstanceOf(DataAccessException.class);
    }
}
