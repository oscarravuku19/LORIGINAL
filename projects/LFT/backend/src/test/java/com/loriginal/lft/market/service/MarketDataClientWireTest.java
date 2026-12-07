package com.loriginal.lft.market.service;

import com.loriginal.lft.market.dto.PythonCandleDto;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What the production {@link MarketDataClient} actually sends to the Python service (local stub server).
 * Proves: integer raw bounds only, GET only (no order or execution calls), errors are not hidden as "no data".
 */
class MarketDataClientWireTest {

    private HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final AtomicReference<String> protocol = new AtomicReference<>();
    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicReference<String> body = new AtomicReference<>("[]");

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            requests.add(ex.getRequestMethod() + " " + ex.getRequestURI());
            protocol.set(ex.getProtocol());
            byte[] resp = body.get().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(status.get(), resp.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private MarketDataClient client() {
        return new MarketDataClient("http://127.0.0.1:" + server.getAddress().getPort(), 3000, 30000);
    }

    @Test
    void sendsIntegerRawBoundsWithGetOverHttp11() {
        body.set("""
                [{"open_time":"2026-12-07T08:00:00Z","open":"1.16000","high":"1.16100","low":"1.15900","close":"1.16050",
                  "tick_volume":10,"real_volume":null,"spread":0,"server_time_raw":1796630400,
                  "time_basis":"BROKER_SERVER_WALL_CLOCK","is_current_bar":false}]
                """);
        List<PythonCandleDto> r = client().getCandlesByServerTime("EURUSD", "H1", 1_796_630_400L, 1_796_637_600L, 500);

        assertThat(requests).containsExactly("GET /candles/EURUSD?timeframe=H1&limit=500&server_from=1796630400&server_to=1796637600");
        assertThat(protocol.get()).isEqualTo("HTTP/1.1");
        assertThat(r).singleElement().satisfies(d -> {
            assertThat(d.serverTimeRaw()).isEqualTo(1_796_630_400L);
            assertThat(d.isCurrentBar()).isFalse();
        });
    }

    @Test
    void latestModeSendsNoBoundsAndNoDatetimes() {
        client().getCandlesByServerTime("EURUSD", "H1", null, null, 10);
        assertThat(requests).containsExactly("GET /candles/EURUSD?timeframe=H1&limit=10");
        assertThat(requests.getFirst()).doesNotContain("from=").doesNotContain("to=");
    }

    @Test
    void pythonErrorIsAnExceptionWithTheStatusAndDetail() {
        status.set(400);
        body.set("{\"detail\":\"server_to must be greater than server_from (half-open window).\"}");
        assertThatThrownBy(() -> client().getCandlesByServerTime("EURUSD", "H1", 10L, 5L, 10))
                .isInstanceOf(MarketDataException.class)
                .hasMessageContaining("HTTP 400").hasMessageContaining("half-open");
    }

    @Test
    void pythonHttpErrorIsReported() {
        status.set(503);
        body.set("{\"detail\":\"MT5 not connected\"}");
        assertThatThrownBy(() -> client().getCandlesByServerTime("EURUSD", "H1", 1_796_630_400L, null, 10))
                .isInstanceOf(MarketDataException.class)
                .hasMessageContaining("503").hasMessageContaining("MT5 not connected");
    }

    @Test
    void unreachableServiceIsReportedNotTreatedAsEmpty() {
        MarketDataClient c = new MarketDataClient("http://127.0.0.1:1", 500, 500);
        assertThatThrownBy(() -> c.getCandlesByServerTime("EURUSD", "H1", 1_796_630_400L, null, 10))
                .isInstanceOf(MarketDataException.class).hasMessageContaining("unavailable");
    }
}
