package com.loriginal.lft.backtest;

import com.loriginal.lft.backtest.BacktestFixtures.ScriptedStrategy;
import com.loriginal.lft.backtest.BacktestFixtures.StubRisk;
import com.loriginal.lft.broker.BrokerStateProvider;
import com.loriginal.lft.broker.BrokerStateProvider.BrokerUnavailableException;
import com.loriginal.lft.risk.api.RiskEngine;
import com.loriginal.lft.strategies.data.IndicatorProvider;
import com.loriginal.lft.strategies.engine.Bar;
import com.loriginal.lft.strategies.engine.StrategyDecision.Direction;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static com.loriginal.lft.backtest.BacktestFixtures.BASE;
import static com.loriginal.lft.backtest.BacktestFixtures.EURUSD;
import static com.loriginal.lft.backtest.BacktestFixtures.candidate;
import static com.loriginal.lft.backtest.BacktestFixtures.close;
import static com.loriginal.lft.backtest.BacktestFixtures.h1Bars;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Service orchestration and HTTP shape on SYNTHETIC fixtures (no Spring context, no I/O). */
class BacktestServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final IndicatorProvider NO_INDICATORS = (symbol, tf, bars, spec) -> Map.of();

    private final List<Bar> bars = h1Bars("1.1000 1.1005 1.0995 1.1000", "1.1002 1.1020 1.0990 1.1010", "1.1010 1.1105 1.1000 1.1100",
            "1.1100 1.1100 1.1100 1.1100", "1.1100 1.1100 1.1100 1.1100");
    private final HistoricalBarSource source = (s, tf, f, t) -> BacktestFixtures.series(s, tf, bars, 10);
    private final BrokerStateProvider broker = mock(BrokerStateProvider.class);

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(value);
        return p;
    }

    private BacktestService service(RiskEngine risk, BrokerStateProvider brokerBean) {
        ScriptedStrategy strategy = ScriptedStrategy.h1Only(1).at(close(0), candidate(Direction.BUY, close(0), "1.1000", "1.0950", "1.1100"));
        return new BacktestService(List.of(strategy), source, NO_INDICATORS, provider(risk), provider(brokerBean), BacktestProperties.defaults(), CLOCK);
    }

    private BacktestRequest request(String strategy, List<String> symbols) {
        return new BacktestRequest(strategy, symbols, BASE, BASE.plusSeconds(5 * 3600), null, null, null, null, null, null, null, null);
    }

    @Test
    void usesBrokerSpecsAndDefaultsAndStoresTheRun() {
        when(broker.symbolSpec("EURUSD")).thenReturn(EURUSD);
        BacktestService s = service(new StubRisk(), broker);

        BacktestReport r = s.run(request("scripted-v1", List.of("eurusd")));

        assertThat(r.specSource()).startsWith("BROKER");
        assertThat(r.specs().get("EURUSD")).isEqualTo(EURUSD);
        assertThat(r.parameters().symbols()).containsExactly("EURUSD");
        assertThat(r.parameters().initialBalance()).isEqualByComparingTo("10000");
        assertThat(r.parameters().accountCurrency()).isEqualTo("USD");
        assertThat(r.parameters().spreadMode()).isEqualTo(SpreadMode.BAR);
        assertThat(r.parameters().slippagePoints()).isEqualByComparingTo("1");
        assertThat(r.parameters().commissionPerLotPerSide()).isEqualByComparingTo("0");
        assertThat(r.createdAt()).isEqualTo(CLOCK.instant());
        assertThat(r.summary().trades()).isEqualTo(1);

        assertThat(s.get(r.id())).containsSame(r);
        assertThat(s.list()).hasSize(1);
        assertThat(s.list().getFirst().id()).isEqualTo(r.id());
        assertThat(s.list().getFirst().resultType()).isEqualTo("BACKTEST");
        assertThat(s.list().getFirst().insufficientSample()).isTrue();
        assertThat(s.get("missing")).isEmpty();
    }

    @Test
    void requestSpecsWinOverTheBroker() {
        BacktestService s = service(new StubRisk(), null);                               // no broker bean at all
        BacktestRequest req = new BacktestRequest("scripted-v1", List.of("EURUSD"), BASE, BASE.plusSeconds(5 * 3600), java.math.BigDecimal.valueOf(5000),
                "eur", SpreadMode.FIXED, 12, java.math.BigDecimal.ZERO, new java.math.BigDecimal("2"), 3, Map.of("EURUSD", EURUSD));
        BacktestReport r = s.run(req);
        assertThat(r.specSource()).isEqualTo("REQUEST");
        assertThat(r.parameters().initialBalance()).isEqualByComparingTo("5000");
        assertThat(r.parameters().accountCurrency()).isEqualTo("EUR");
        assertThat(r.parameters().spreadMode()).isEqualTo(SpreadMode.FIXED);
        assertThat(r.parameters().maxHoldingBars()).isEqualTo(3);
        assertThat(r.trades().getFirst().commission()).isEqualByComparingTo("4.00");
    }

    @Test
    void brokerUnavailableFailsWithAClearMessage() {
        when(broker.symbolSpec("EURUSD")).thenThrow(new BrokerUnavailableException("Python service down"));
        assertThatThrownBy(() -> service(new StubRisk(), broker).run(request("scripted-v1", List.of("EURUSD"))))
                .isInstanceOf(BacktestUnavailableException.class)
                .hasMessageContaining("broker spec for EURUSD unavailable")
                .hasMessageContaining("Python service down");
        assertThatThrownBy(() -> service(new StubRisk(), null).run(request("scripted-v1", List.of("EURUSD"))))
                .isInstanceOf(BacktestUnavailableException.class).hasMessageContaining("BrokerStateProvider");
    }

    @Test
    void missingRiskEngineFailsInsteadOfSkippingRisk() {
        assertThatThrownBy(() -> service(null, broker).run(request("scripted-v1", List.of("EURUSD"))))
                .isInstanceOf(BacktestUnavailableException.class).hasMessageContaining("RiskEngine");
    }

    @Test
    void invalidRequestsAreRejected() {
        BacktestService s = service(new StubRisk(), broker);
        assertThatThrownBy(() -> s.run(request("nope", List.of("EURUSD")))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("unknown strategy");
        assertThatThrownBy(() -> s.run(request("scripted-v1", List.of()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> s.run(request("scripted-v1", List.of("EUR USD;")))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("invalid symbol");
        assertThatThrownBy(() -> s.run(new BacktestRequest("scripted-v1", List.of("EURUSD"), BASE, BASE, null, null, null, null, null, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("fromUtc must be before toUtc");
        assertThatThrownBy(() -> s.run(new BacktestRequest("scripted-v1", List.of("EURUSD"), Instant.parse("2029-12-31T00:00:00Z"),
                Instant.parse("2030-02-01T00:00:00Z"), null, null, null, null, null, null, null, null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("future");
        assertThatThrownBy(() -> s.run(new BacktestRequest("scripted-v1", List.of("EURUSD"), BASE, Instant.parse("2030-01-01T00:00:00Z"), null, null, null, null,
                null, null, null, null))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("window longer than");
        assertThatThrownBy(() -> s.run(new BacktestRequest("scripted-v1", List.of("EURUSD"), BASE, BASE.plusSeconds(3600), null, null, SpreadMode.FIXED, null,
                null, null, null, null))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("fixedSpreadPoints");
        assertThatThrownBy(() -> s.run(new BacktestRequest("scripted-v1", List.of("EURUSD"), BASE, BASE.plusSeconds(3600), java.math.BigDecimal.ZERO, null,
                null, null, null, null, null, null))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("initialBalance");
    }

    @Test
    void oldestRunsAreEvictedBeyondTheLimit() {
        when(broker.symbolSpec("EURUSD")).thenReturn(EURUSD);
        BacktestProperties small = new BacktestProperties(java.math.BigDecimal.valueOf(10_000), "USD", SpreadMode.BAR, java.math.BigDecimal.ONE,
                java.math.BigDecimal.ZERO, 300, 8, 1500, 2);
        ScriptedStrategy strategy = ScriptedStrategy.h1Only(1);
        BacktestService s = new BacktestService(List.of(strategy), source, NO_INDICATORS, provider(new StubRisk()), provider(broker), small, CLOCK);
        String first = s.run(request("scripted-v1", List.of("EURUSD"))).id();
        s.run(request("scripted-v1", List.of("EURUSD")));
        String third = s.run(request("scripted-v1", List.of("EURUSD"))).id();
        assertThat(s.list()).hasSize(2);
        assertThat(s.get(first)).isEmpty();
        assertThat(s.list().getFirst().id()).isEqualTo(third);                           // newest first
    }

    // ── HTTP ─────────────────────────────────────────────────────────────────

    private static final String BODY = "{\"strategyId\":\"scripted-v1\",\"symbols\":[\"EURUSD\"],\"fromUtc\":\"2025-01-06T00:00:00Z\","
            + "\"toUtc\":\"2025-01-06T05:00:00Z\",\"spreadMode\":\"FIXED\",\"fixedSpreadPoints\":10,\"slippagePoints\":1}";

    @Test
    void httpRunListAndGet() throws Exception {
        when(broker.symbolSpec("EURUSD")).thenReturn(EURUSD);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new BacktestController(service(new StubRisk(), broker))).build();

        String response = mvc.perform(post("/api/v1/backtests").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.resultType").value("BACKTEST"))
                .andExpect(jsonPath("$.data.summary.trades").value(1))
                .andExpect(jsonPath("$.data.insufficientSample").value(true))
                .andExpect(jsonPath("$.data.trades[0].exitReason").value("TP"))
                .andExpect(jsonPath("$.data.parameters.spreadMode").value("FIXED"))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).contains("not proof of profitability");
        String id = com.jayway.jsonpath.JsonPath.read(response, "$.data.id");

        mvc.perform(get("/api/v1/backtests"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(id))
                .andExpect(jsonPath("$.data[0].resultType").value("BACKTEST"));
        mvc.perform(get("/api/v1/backtests/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(id));
        mvc.perform(get("/api/v1/backtests/unknown")).andExpect(status().isNotFound());
    }

    @Test
    void httpErrorMapping() throws Exception {
        when(broker.symbolSpec("EURUSD")).thenReturn(EURUSD);
        MockMvc ok = MockMvcBuilders.standaloneSetup(new BacktestController(service(new StubRisk(), broker))).build();
        ok.perform(post("/api/v1/backtests").contentType(MediaType.APPLICATION_JSON).content(BODY.replace("scripted-v1", "other")))
                .andExpect(status().isBadRequest());

        HistoricalBarSource broken = (s, tf, f, t) -> {
            throw new BacktestDataException("invalid bar for EURUSD H1: unexpected time_basis 'UTC'");
        };
        BacktestService dataFail = new BacktestService(List.of(ScriptedStrategy.h1Only(1)), broken, NO_INDICATORS, provider(new StubRisk()),
                provider(broker), BacktestProperties.defaults(), CLOCK);
        String body422 = MockMvcBuilders.standaloneSetup(new BacktestController(dataFail)).build()
                .perform(post("/api/v1/backtests").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnprocessableEntity())
                .andReturn().getResponse().getContentAsString();
        assertThat(body422).contains("Backtest aborted").contains("time_basis");

        when(broker.symbolSpec("EURUSD")).thenThrow(new BrokerUnavailableException("down"));
        MockMvcBuilders.standaloneSetup(new BacktestController(service(new StubRisk(), broker))).build()
                .perform(post("/api/v1/backtests").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isServiceUnavailable());
    }
}
