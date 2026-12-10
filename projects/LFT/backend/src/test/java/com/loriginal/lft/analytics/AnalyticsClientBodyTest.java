package com.loriginal.lft.analytics;

import com.loriginal.lft.analytics.dto.PythonAnalysisRequest;
import com.loriginal.lft.analytics.dto.PythonAnalysisResponse;
import com.loriginal.lft.analytics.dto.PythonOhlcvBar;
import com.loriginal.lft.analytics.service.AnalyticsClient;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Sends a real HTTP request from the production {@link AnalyticsClient} to a local
 * HTTP server and inspects what actually arrives on the wire.
 *
 * <p>Regression test for the HTTP 422 {@code {"loc":["body"],"type":"missing"}} error:
 * the JDK HttpClient defaulted to HTTP/2 and sent an {@code Upgrade: h2c} handshake,
 * which uvicorn rejects ("Unsupported upgrade request"), losing the POST body.</p>
 */
class AnalyticsClientBodyTest {

    private static final String STUB_OK_RESPONSE = """
            {"symbol":"EURUSD","timeframe":"H1","bars_analysed":2,
             "indicators":[],"swing_points":[],"sr_levels":[],
             "classifications":[],
             "structure_events":[{"event_type":"BOS","direction":"BULLISH",
               "level_price":1.08600000,"pivot_time":"2026-11-01T00:00:00Z",
               "confirmation_time":"2026-11-01T02:00:00Z",
               "break_time":"2026-11-01T03:00:00Z","close_price":1.08620000,
               "description":"Bullish break of confirmed swing high"}],
             "insufficient_data_warnings":[]}
            """;

    private HttpServer server;
    private final AtomicReference<String> method      = new AtomicReference<>();
    private final AtomicReference<String> path        = new AtomicReference<>();
    private final AtomicReference<String> contentType = new AtomicReference<>();
    private final AtomicReference<String> upgrade     = new AtomicReference<>();
    private final AtomicReference<String> protocol    = new AtomicReference<>();
    private final AtomicReference<String> body        = new AtomicReference<>();

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/analysis/compute", exchange -> {
            method.set(exchange.getRequestMethod());
            path.set(exchange.getRequestURI().getPath());
            protocol.set(exchange.getProtocol());
            contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            upgrade.set(exchange.getRequestHeaders().getFirst("Upgrade"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));

            byte[] resp = STUB_OK_RESPONSE.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void sendsNonEmptyJsonBodyOverHttp11WithoutUpgrade() {
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        AnalyticsClient client = new AnalyticsClient(baseUrl, 3000, 30000);

        PythonAnalysisRequest request = new PythonAnalysisRequest(
                "EURUSD", "H1",
                List.of(
                        new PythonOhlcvBar(Instant.parse("2026-11-01T00:00:00Z"),
                                new BigDecimal("1.08500000"), new BigDecimal("1.08550000"),
                                new BigDecimal("1.08450000"), new BigDecimal("1.08520000"), 100L),
                        new PythonOhlcvBar(Instant.parse("2026-11-01T01:00:00Z"),
                                new BigDecimal("1.08520000"), new BigDecimal("1.08570000"),
                                new BigDecimal("1.08470000"), new BigDecimal("1.08540000"), 110L)),
                List.of(20, 50, 200), 14, 14, 14, 5);

        Optional<PythonAnalysisResponse> response = client.computeAnalysis(request);

        String json = body.get();
        System.out.println("=== BODY RECEIVED BY SERVER (" + protocol.get() + ") ===");
        System.out.println(json);

        // Transport
        assertEquals("POST", method.get());
        assertEquals("/analysis/compute", path.get());
        assertEquals("HTTP/1.1", protocol.get());
        assertNull(upgrade.get(), "Client must not send an Upgrade header (uvicorn rejects h2c)");
        assertNotNull(contentType.get(), "Content-Type header missing");
        assertTrue(contentType.get().startsWith("application/json"),
                "Content-Type was: " + contentType.get());

        // Body present
        assertNotNull(json, "Server received no body");
        assertFalse(json.isBlank(), "Server received an empty body");

        // Top-level fields Python requires
        for (String field : List.of("symbol", "timeframe", "bars", "ema_periods",
                "rsi_period", "atr_period", "adx_period", "swing_lookback")) {
            assertTrue(json.contains("\"" + field + "\""), "missing field: " + field);
        }

        // Candle data
        for (String field : List.of("open_time", "open", "high", "low", "close", "tick_volume")) {
            assertTrue(json.contains("\"" + field + "\""), "missing bar field: " + field);
        }
        assertTrue(json.contains("\"EURUSD\""));
        assertTrue(json.contains("2026-11-01T00:00:00Z"),
                "open_time should be an ISO-8601 string");
        assertTrue(json.contains("1.085"), "candle prices missing");

        // Response parsed
        assertTrue(response.isPresent());
        assertEquals("EURUSD", response.get().symbol());
        assertNotNull(response.get().structureEvents());
        assertEquals(1, response.get().structureEvents().size());
        assertEquals("BOS", response.get().structureEvents().get(0).eventType());
        assertEquals("BULLISH", response.get().structureEvents().get(0).direction());
        assertEquals(new BigDecimal("1.08600000"),
                response.get().structureEvents().get(0).levelPrice());
        assertEquals(Instant.parse("2026-11-01T03:00:00Z"),
                response.get().structureEvents().get(0).breakTime());
    }

    /**
     * Records what the previous configuration (default JDK HttpClient, HTTP/2 preferred)
     * puts on the wire, to document the root cause.
     */
    @Test
    void defaultJdkClientSendsH2cUpgradeHeader() {
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        org.springframework.web.client.RestClient legacy = org.springframework.web.client.RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(new org.springframework.http.client.JdkClientHttpRequestFactory())
                .build();

        legacy.post()
                .uri("/analysis/compute")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .body(java.util.Map.of("symbol", "EURUSD"))
                .retrieve()
                .toBodilessEntity();

        System.out.println("=== LEGACY CLIENT: Upgrade header = " + upgrade.get() + " ===");
        assertEquals("h2c", upgrade.get(),
                "Default JDK client is expected to request an HTTP/2 cleartext upgrade");
    }
}
