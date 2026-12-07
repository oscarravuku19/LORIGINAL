package com.loriginal.lft.strategies.controller;

import com.loriginal.lft.strategies.StrategyFixtures;
import com.loriginal.lft.strategies.StrategyFixtures.H1;
import com.loriginal.lft.strategies.scan.StrategyScanProperties;
import com.loriginal.lft.strategies.scan.StrategyScanService;
import com.loriginal.lft.strategies.trendpullback.TrendPullbackParameters;
import com.loriginal.lft.strategies.trendpullback.TrendPullbackStrategy;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** HTTP shape of the strategy API (standalone MockMvc, SYNTHETIC fixtures, no Spring context, no I/O). */
class StrategyControllerTest {

    private final StrategyScanService service = new StrategyScanService(
            List.of(new TrendPullbackStrategy(TrendPullbackParameters.defaults())),
            (symbol, req, now) -> req.timeframe().equals("H4") ? StrategyFixtures.h4(true, "1.10500") : H1.buy().snapshot(),
            StrategyScanProperties.defaults(), Clock.fixed(StrategyFixtures.NOW, ZoneOffset.UTC));
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new StrategyController(service)).build();

    @Test
    void listsStrategiesWithParametersAndExecutionDisabled() throws Exception {
        mvc.perform(get("/api/v1/strategies"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("trend-pullback-v1"))
                .andExpect(jsonPath("$.data[0].parameters.trendSlowEma").value(200))
                .andExpect(jsonPath("$.data[0].executionEnabled").value(false))
                .andExpect(jsonPath("$.data[0].defaultSymbols[7]").value("XAUUSD"));
    }

    @Test
    void scanThenLatest() throws Exception {
        mvc.perform(get("/api/v1/strategies/trend-pullback-v1/scan/latest")).andExpect(status().isNotFound());

        mvc.perform(post("/api/v1/strategies/trend-pullback-v1/scan").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"symbols\":[\"EURUSD\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.results[0].status").value("CANDIDATE"))
                .andExpect(jsonPath("$.data.results[0].direction").value("BUY"))
                .andExpect(jsonPath("$.data.results[0].stopLoss").value(1.09985))
                .andExpect(jsonPath("$.data.results[0].checks.length()").value(6));

        mvc.perform(get("/api/v1/strategies/trend-pullback-v1/scan/latest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.candidates[0].symbol").value("EURUSD"));
    }

    @Test
    void badInputIs400() throws Exception {
        mvc.perform(post("/api/v1/strategies/unknown/scan")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/strategies/trend-pullback-v1/evaluate/EUR$USD")).andExpect(status().isBadRequest());
    }
}
