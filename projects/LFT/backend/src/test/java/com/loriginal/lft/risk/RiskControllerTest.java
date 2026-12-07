package com.loriginal.lft.risk;

import com.loriginal.lft.broker.BrokerDeal;
import com.loriginal.lft.broker.BrokerStateProvider;
import com.loriginal.lft.broker.BrokerStateProvider.BrokerUnavailableException;
import com.loriginal.lft.risk.api.KillSwitch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;

import static com.loriginal.lft.risk.RiskFixtures.NOW;
import static com.loriginal.lft.risk.RiskFixtures.d;
import static com.loriginal.lft.risk.RiskFixtures.position;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** HTTP shape of the risk API (standalone MockMvc, mocked broker, SYNTHETIC data). */
class RiskControllerTest {

    private static final String BUY_JSON = """
            {"strategyId":"trend-pullback-v1","strategyVersion":"1","candidateRef":"c1","symbol":"EURUSD","side":"BUY",
             "entryReference":1.10010,"stopLoss":1.09810,"takeProfit":1.10410,"rewardRiskTarget":2.0,"maxStopDistance":0.00210}
            """;

    private BrokerStateProvider broker;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        broker = mock(BrokerStateProvider.class);
        KillSwitch kill = mock(KillSwitch.class);
        when(kill.state()).thenReturn(new KillSwitch.State(false, null, null, null));
        when(broker.account()).thenReturn(RiskFixtures.account("10000", "10000"));
        when(broker.symbolSpec("EURUSD")).thenReturn(RiskFixtures.eurusd().build());
        when(broker.symbolSpec("GBPUSD")).thenReturn(RiskFixtures.gbpusd().build());
        when(broker.positions()).thenReturn(List.of());
        when(broker.deals(any(), any())).thenReturn(List.of());
        RiskParameters p = RiskParameters.defaults();
        LiveRiskGateway gateway = new LiveRiskGateway(broker, new DefaultRiskEngine(p), kill,
                Clock.fixed(NOW, ZoneOffset.UTC), p);
        mvc = MockMvcBuilders.standaloneSetup(new RiskController(p, new RiskExposureService(gateway, p), gateway)).build();
    }

    @Test
    void configShowsEffectiveParameters() throws Exception {
        mvc.perform(get("/api/v1/risk/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.riskPerTradePercent").value(0.25))
                .andExpect(jsonPath("$.data.maxOpenPositions").value(3))
                .andExpect(jsonPath("$.data.maxAggregateOpenRiskPercent").value(0.75))
                .andExpect(jsonPath("$.data.blockedSessionsUtc[0]").value("21:00-23:00"))
                .andExpect(jsonPath("$.data.requireDemoAccount").value(true));
    }

    @Test
    void evaluateIsADryRunReturningTheFullDecision() throws Exception {
        mvc.perform(post("/api/v1/risk/evaluate").contentType(MediaType.APPLICATION_JSON).content(BUY_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("APPROVED"))
                .andExpect(jsonPath("$.data.volume").value(0.12))
                .andExpect(jsonPath("$.data.checks.length()").value(21))
                .andExpect(jsonPath("$.data.checks[0].name").value("trade-preparation"))
                .andExpect(jsonPath("$.data.checks[0].passed").value(true))
                .andExpect(jsonPath("$.data.checks[1].name").value("kill-switch"))
                .andExpect(jsonPath("$.data.parameters.riskPerTradePercent").value(0.25))
                .andExpect(jsonPath("$.data.entryPrice").value(1.10010));
    }

    @Test
    void evaluateReturnsRejectionAsData() throws Exception {
        String wrongSide = BUY_JSON.replace("\"stopLoss\":1.09810", "\"stopLoss\":1.10100");
        mvc.perform(post("/api/v1/risk/evaluate").contentType(MediaType.APPLICATION_JSON).content(wrongSide))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("REJECTED"))
                .andExpect(jsonPath("$.data.reasons[0]").value(org.hamcrest.Matchers.startsWith("trade-preparation")))
                .andExpect(jsonPath("$.data.checks[0].name").value("trade-preparation"));
    }

    /** A raw intent without the strategy's maximum stop cannot be prepared: rejected, never guessed. */
    @Test
    void evaluateRejectsIntentsWithoutStrategyHints() throws Exception {
        String noHints = BUY_JSON.replace(",\"rewardRiskTarget\":2.0,\"maxStopDistance\":0.00210", "");
        mvc.perform(post("/api/v1/risk/evaluate").contentType(MediaType.APPLICATION_JSON).content(noHints))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("REJECTED"))
                .andExpect(jsonPath("$.data.reasons[0]").value(org.hamcrest.Matchers.containsString("maximum stop distance not supplied")));
    }

    @Test
    void evaluateFailsClosedWhenBrokerIsDown() throws Exception {
        when(broker.account()).thenThrow(new BrokerUnavailableException("down"));
        mvc.perform(post("/api/v1/risk/evaluate").contentType(MediaType.APPLICATION_JSON).content(BUY_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("REJECTED"))
                .andExpect(jsonPath("$.data.checks[0].name").value("broker-state"))
                .andExpect(jsonPath("$.data.checks[0].passed").value(false));
    }

    @Test
    void evaluateRejectsMalformedIntents() throws Exception {
        mvc.perform(post("/api/v1/risk/evaluate").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"symbol\":\"EURUSD\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/risk/evaluate").contentType(MediaType.APPLICATION_JSON).content("not json"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void exposureReportsOpenRiskPnlAndUtilisation() throws Exception {
        when(broker.positions()).thenReturn(List.of(
                position(1, "GBPUSD", "BUY", "0.15", "1.30000", "1.29800", "-20", "-1")));
        when(broker.deals(any(), any())).thenReturn(List.of(new BrokerDeal(1, 1, 1, "EURUSD", "SELL", "OUT", d("0.1"),
                d("1.1"), d("5"), d("0"), d("0"), d("0"), 1_796_800_000L, null, 0L, "c")));
        mvc.perform(get("/api/v1/risk/exposure"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.openPositionCount").value(1))
                .andExpect(jsonPath("$.data.allPositionsValued").value(true))
                .andExpect(jsonPath("$.data.totalOpenRisk").value(30.0))
                .andExpect(jsonPath("$.data.totalOpenRiskPercent").value(0.3))
                .andExpect(jsonPath("$.data.openRiskByCurrency.GBP").value(30.0))
                .andExpect(jsonPath("$.data.openRiskByCurrency.USD").value(30.0))
                .andExpect(jsonPath("$.data.positions[0].openRisk").value(30.0))
                .andExpect(jsonPath("$.data.positions[0].floatingPnl").value(-21.0))
                .andExpect(jsonPath("$.data.realizedPnlToday").value(5.0))
                .andExpect(jsonPath("$.data.dailyPnl").value(-16.0))
                .andExpect(jsonPath("$.data.dailyLoss").value(16.0))
                .andExpect(jsonPath("$.data.limits[1].name").value("aggregateOpenRisk"))
                .andExpect(jsonPath("$.data.limits[1].limit").value(75.0))
                .andExpect(jsonPath("$.data.limits[1].utilisationPercent").value(40.0));
    }

    @Test
    void exposureFlagsPositionsWithoutStopLoss() throws Exception {
        when(broker.positions()).thenReturn(List.of(position(1, "GBPUSD", "BUY", "0.15", "1.30000", null, "0", "0")));
        mvc.perform(get("/api/v1/risk/exposure"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allPositionsValued").value(false))
                .andExpect(jsonPath("$.data.positions[0].openRisk").doesNotExist())
                .andExpect(jsonPath("$.data.positions[0].note").value(org.hamcrest.Matchers.containsString("unbounded")));
    }

    @Test
    void exposureIs503WhenBrokerIsDown() throws Exception {
        when(broker.account()).thenThrow(new BrokerUnavailableException("down"));
        mvc.perform(get("/api/v1/risk/exposure"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.success").value(false));
    }
}
