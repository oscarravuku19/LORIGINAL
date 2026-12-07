package com.loriginal.lft.broker;

import com.loriginal.lft.broker.BrokerStateProvider.BrokerUnavailableException;
import com.loriginal.lft.market.time.BrokerTimeConverter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** HTTP shape of the read-only broker API (standalone MockMvc, mocked provider, SYNTHETIC data). */
class BrokerControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");
    private static final BrokerTimeConverter TIME = BrokerTimeConverter.metaQuotesDemo();

    private BrokerStateProvider broker;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        broker = mock(BrokerStateProvider.class);
        mvc = MockMvcBuilders.standaloneSetup(new BrokerController(broker, TIME, Clock.fixed(NOW, ZoneOffset.UTC))).build();
    }

    private static BrokerPosition position(long raw) {
        return new BrokerPosition(5, 5, "EURUSD", "BUY", new BigDecimal("0.1"), new BigDecimal("1.1"),
                new BigDecimal("1.09"), new BigDecimal("1.12"), new BigDecimal("1.1"), BigDecimal.ZERO, BigDecimal.ZERO,
                raw, null, 0, "c");
    }

    private static BrokerDeal deal(long raw) {
        return new BrokerDeal(9, 8, 5, "EURUSD", "SELL", "OUT", new BigDecimal("0.1"), new BigDecimal("1.1"),
                BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, raw, null, 0, "c");
    }

    @Test
    void accountIsReturnedInEnvelope() throws Exception {
        when(broker.account()).thenReturn(new BrokerAccount(116728040L, "MetaQuotes-Demo", "MQ", "USD",
                new BigDecimal("10000"), new BigDecimal("10000"), BigDecimal.ZERO, new BigDecimal("10000"), null, 100,
                "DEMO", true, true));
        mvc.perform(get("/api/v1/broker/account"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.login").value(116728040))
                .andExpect(jsonPath("$.data.trade_mode").value("DEMO"));
    }

    @Test
    void positionsIncludeUtcTime() throws Exception {
        long raw = 1_796_800_000L;
        when(broker.positions()).thenReturn(List.of(position(raw)));
        String json = mvc.perform(get("/api/v1/broker/positions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].position.ticket").value(5))
                .andExpect(jsonPath("$.data[0].position.time_raw").value(raw))
                .andReturn().getResponse().getContentAsString();
        assertThat(json).contains(TIME.toUtc(raw).toString());
    }

    @Test
    void dealsDefaultToTodayUtcUntilNow() throws Exception {
        when(broker.deals(any(), any())).thenReturn(List.of(deal(1_796_800_100L)));
        mvc.perform(get("/api/v1/broker/deals"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].deal.entry").value("OUT"));
        ArgumentCaptor<Instant> from = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> to = ArgumentCaptor.forClass(Instant.class);
        verify(broker).deals(from.capture(), to.capture());
        assertThat(from.getValue()).isEqualTo(Instant.parse("2026-12-09T00:00:00Z"));
        assertThat(to.getValue()).isEqualTo(NOW);
    }

    @Test
    void dealsAcceptUtcIsoWindow() throws Exception {
        when(broker.deals(any(), any())).thenReturn(List.of());
        mvc.perform(get("/api/v1/broker/deals").param("from", "2026-12-01T00:00:00Z").param("to", "2026-12-02T12:30:00Z"))
                .andExpect(status().isOk());
        verify(broker).deals(Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-02T12:30:00Z"));
    }

    @Test
    void invalidDealWindowsAre400() throws Exception {
        mvc.perform(get("/api/v1/broker/deals").param("from", "2026-12-02T00:00:00Z").param("to", "2026-12-01T00:00:00Z"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/broker/deals").param("from", "2026-01-01T00:00:00Z").param("to", "2026-12-01T00:00:00Z"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/broker/deals").param("from", "not-a-date")).andExpect(status().isBadRequest());
    }

    @Test
    void specIncludesTickTimeUtc() throws Exception {
        long msc = 1_796_810_400_123L;
        SymbolSpec spec = new SymbolSpec("EURUSD", 5, new BigDecimal("0.00001"), new BigDecimal("0.00001"),
                BigDecimal.ONE, BigDecimal.ONE, null, new BigDecimal("100000"), new BigDecimal("0.01"),
                new BigDecimal("100"), new BigDecimal("0.01"), "EUR", "USD", "EUR", 0, 0, 10, "FULL", 2,
                new BigDecimal("1.1"), new BigDecimal("1.1001"), msc);
        when(broker.symbolSpec("EURUSD")).thenReturn(spec);
        String json = mvc.perform(get("/api/v1/broker/symbols/EURUSD/spec"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.spec.symbol").value("EURUSD"))
                .andReturn().getResponse().getContentAsString();
        assertThat(json).contains(TIME.toUtcMillis(msc).toString());
    }

    @Test
    void unknownSymbolIs404AndBadSymbolIs400() throws Exception {
        when(broker.symbolSpec("NOPE")).thenThrow(new UnknownSymbolException("NOPE"));
        mvc.perform(get("/api/v1/broker/symbols/NOPE/spec")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/broker/symbols/EUR$USD/spec")).andExpect(status().isBadRequest());
    }

    @Test
    void brokerUnavailableIs503EverywhereAndNeverLeaksStackTraces() throws Exception {
        when(broker.account()).thenThrow(new BrokerUnavailableException("Python service returned HTTP 503 for /account"));
        when(broker.positions()).thenThrow(new BrokerUnavailableException("down"));
        when(broker.deals(any(), any())).thenThrow(new BrokerUnavailableException("down"));
        when(broker.symbolSpec("EURUSD")).thenThrow(new BrokerUnavailableException("down"));
        for (String path : List.of("/api/v1/broker/account", "/api/v1/broker/positions", "/api/v1/broker/deals",
                "/api/v1/broker/symbols/EURUSD/spec")) {
            mvc.perform(get(path))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Exception"))));
        }
    }
}
