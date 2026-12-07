package com.loriginal.lft.market.tick;

import com.loriginal.lft.common.ApiResponse;
import com.loriginal.lft.market.time.BrokerTimeConverter;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Tick classification against a local stub of the Python service (no MT5, no network). */
class TickServiceTest {

    /** Winter: broker wall 12:09:36 on 2026-12-07 is 10:09:36 UTC (+2 h). */
    private static final long WINTER_RAW = LocalDateTime.of(2026, 12, 7, 12, 9, 36).toEpochSecond(ZoneOffset.UTC);
    private static final Instant NOW = Instant.parse("2026-12-07T10:09:40Z");

    private HttpServer server;
    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicReference<String> body = new AtomicReference<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private TickClient client;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            requests.add(ex.getRequestMethod() + " " + ex.getRequestURI());
            byte[] b = body.get().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status.get(), b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        server.start();
        client = new TickClient("http://127.0.0.1:" + server.getAddress().getPort(), 1000, 2000);
        body.set(tickJson(WINTER_RAW, WINTER_RAW * 1000 + 819, "1.08562", "1.08565", "BROKER_SERVER_WALL_CLOCK"));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private TickService service(Instant now, long maxAgeSeconds) {
        return new TickService(client, BrokerTimeConverter.metaQuotesDemo(),
                Clock.fixed(now, ZoneOffset.UTC), maxAgeSeconds, 10);
    }

    private static String tickJson(Long raw, Long msc, String bid, String ask, String basis) {
        return "{\"time\":\"" + (raw == null ? "1970-01-01T00:00:00Z" : Instant.ofEpochSecond(raw)) + "\""
                + ",\"bid\":" + bid + ",\"ask\":" + ask + ",\"last\":null,\"spread_points\":3,\"digits\":5"
                + ",\"time_msc\":" + msc + ",\"server_time_raw\":" + raw
                + ",\"time_basis\":" + (basis == null ? "null" : "\"" + basis + "\"") + "}";
    }

    private static final String BASIS = "BROKER_SERVER_WALL_CLOCK";

    @Test
    void freshTickKeepsMillisecondPrecisionAndAge() {
        TickResponse t = service(NOW, 120).tick("EURUSD");
        assertThat(t.status()).isEqualTo(TickStatus.FRESH);
        assertThat(t.reason()).isNull();
        assertThat(t.timeUtc()).isEqualTo(Instant.parse("2026-12-07T10:09:36.819Z"));
        assertThat(t.ageMs()).isEqualTo(3181L);
        assertThat(t.serverTimeRaw()).isEqualTo(WINTER_RAW);
        assertThat(t.timeMsc()).isEqualTo(WINTER_RAW * 1000 + 819);
        assertThat(t.bid()).isEqualByComparingTo("1.08562");
        assertThat(t.ask()).isEqualByComparingTo("1.08565");
        assertThat(t.spreadPoints()).isEqualTo(3);
        assertThat(t.digits()).isEqualTo(5);
        assertThat(requests).containsExactly("GET /ticks/EURUSD");
    }

    @Test
    void secondPrecisionWhenPythonSendsNoTimeMsc() {
        body.set(tickJson(WINTER_RAW, null, "1.08562", "1.08565", BASIS));
        TickResponse t = service(NOW, 120).tick("EURUSD");
        assertThat(t.status()).isEqualTo(TickStatus.FRESH);
        assertThat(t.timeUtc()).isEqualTo(Instant.parse("2026-12-07T10:09:36Z"));
        assertThat(t.timeMsc()).isNull();
    }

    @Test
    void summerTickUsesPlusThreeHours() {
        long raw = LocalDateTime.of(2026, 7, 15, 15, 0, 0).toEpochSecond(ZoneOffset.UTC);
        body.set(tickJson(raw, raw * 1000, "1.1", "1.2", BASIS));
        TickResponse t = service(Instant.parse("2026-07-15T12:00:30Z"), 120).tick("EURUSD");
        assertThat(t.status()).isEqualTo(TickStatus.FRESH);
        assertThat(t.timeUtc()).isEqualTo(Instant.parse("2026-07-15T12:00:00Z"));
    }

    @Test
    void oldTickIsStaleWithAge() {
        TickResponse t = service(Instant.parse("2026-12-07T10:20:00Z"), 120).tick("EURUSD");
        assertThat(t.status()).isEqualTo(TickStatus.STALE);
        assertThat(t.ageMs()).isEqualTo(623_181L);
        assertThat(t.reason()).contains("623 s old");
        assertThat(t.bid()).isNotNull();
    }

    @Test
    void maxAgeIsConfigurable() {
        Instant now = Instant.parse("2026-12-07T10:10:36.819Z"); // exactly 60 s old
        assertThat(service(now, 60).tick("EURUSD").status()).isEqualTo(TickStatus.FRESH);
        assertThat(service(now.plusMillis(1), 60).tick("EURUSD").status()).isEqualTo(TickStatus.STALE);
        assertThat(service(now, 30).tick("EURUSD").status()).isEqualTo(TickStatus.STALE);
    }

    @Test
    void httpErrorIsUnavailable() {
        status.set(503);
        body.set("{\"detail\":\"MT5 not connected\"}");
        TickResponse t = service(NOW, 120).tick("EURUSD");
        assertThat(t.status()).isEqualTo(TickStatus.UNAVAILABLE);
        assertThat(t.reason()).contains("HTTP 503");
        assertThat(t.bid()).isNull();
        assertThat(t.timeUtc()).isNull();
        assertThat(t.ageMs()).isNull();
    }

    @Test
    void unknownSymbolIsUnavailable() {
        status.set(404);
        body.set("{\"detail\":\"no tick\"}");
        assertThat(service(NOW, 120).tick("NOPE").status()).isEqualTo(TickStatus.UNAVAILABLE);
    }

    @Test
    void connectionRefusedIsUnavailable() {
        server.stop(0);
        TickResponse t = service(NOW, 120).tick("EURUSD");
        assertThat(t.status()).isEqualTo(TickStatus.UNAVAILABLE);
        assertThat(t.reason()).contains("unavailable");
    }

    @Test
    void unparsableBodyIsUnavailable() {
        body.set("<html>gateway</html>");
        assertThat(service(NOW, 120).tick("EURUSD").status()).isEqualTo(TickStatus.UNAVAILABLE);
    }

    @Test
    void epoch1970TickIsInvalid() {
        body.set("{\"time\":\"1970-01-01T00:00:00Z\",\"bid\":0,\"ask\":0,\"time_msc\":0,\"server_time_raw\":0,\"time_basis\":\"" + BASIS + "\"}");
        TickResponse t = service(NOW, 120).tick("EURUSD");
        assertThat(t.status()).isEqualTo(TickStatus.INVALID);
        assertThat(t.reason()).contains("implausible tick time");
        assertThat(t.timeUtc()).isNull();
        assertThat(t.ageMs()).isNull();
    }

    @Test
    void zeroOrMissingOrCrossedPricesAreInvalid() {
        body.set(tickJson(WINTER_RAW, null, "0", "0", BASIS));
        assertThat(service(NOW, 120).tick("EURUSD").reason()).contains("non-positive");
        body.set(tickJson(WINTER_RAW, null, "1.5", "1.4", BASIS));
        TickResponse crossed = service(NOW, 120).tick("EURUSD");
        assertThat(crossed.status()).isEqualTo(TickStatus.INVALID);
        assertThat(crossed.reason()).contains("crossed");
        body.set("{\"server_time_raw\":" + WINTER_RAW + ",\"time_basis\":\"" + BASIS + "\"}");
        TickResponse missing = service(NOW, 120).tick("EURUSD");
        assertThat(missing.status()).isEqualTo(TickStatus.INVALID);
        assertThat(missing.reason()).contains("without bid/ask");
    }

    @Test
    void missingRawOrWrongBasisIsInvalid() {
        body.set("{\"time\":\"2026-12-07T12:09:36Z\",\"bid\":1.1,\"ask\":1.2}");
        TickResponse noRaw = service(NOW, 120).tick("EURUSD");
        assertThat(noRaw.status()).isEqualTo(TickStatus.INVALID);
        assertThat(noRaw.reason()).contains("server_time_raw");

        body.set(tickJson(WINTER_RAW, null, "1.1", "1.2", "UTC"));
        TickResponse basis = service(NOW, 120).tick("EURUSD");
        assertThat(basis.status()).isEqualTo(TickStatus.INVALID);
        assertThat(basis.reason()).contains("time_basis");
    }

    @Test
    void timeMscDisagreeingWithRawSecondIsInvalid() {
        body.set(tickJson(WINTER_RAW, (WINTER_RAW + 5) * 1000, "1.1", "1.2", BASIS));
        TickResponse t = service(NOW, 120).tick("EURUSD");
        assertThat(t.status()).isEqualTo(TickStatus.INVALID);
        assertThat(t.reason()).contains("disagrees");
    }

    @Test
    void tickFromTheFutureIsInvalid() {
        TickResponse t = service(Instant.parse("2026-12-07T10:09:00Z"), 120).tick("EURUSD"); // tick is 36.8 s ahead
        assertThat(t.status()).isEqualTo(TickStatus.INVALID);
        assertThat(t.reason()).contains("in the future");
        assertThat(t.timeUtc()).isNotNull();
    }

    @Test
    void dstGapIsRefusedNotGuessed() {
        // 2026-03-29 03:30 wall does not exist in Europe/Athens (03:00 -> 04:00).
        long raw = LocalDateTime.of(2026, 3, 29, 3, 30, 0).toEpochSecond(ZoneOffset.UTC);
        body.set(tickJson(raw, raw * 1000, "1.1", "1.2", BASIS));
        TickResponse t = service(Instant.parse("2026-03-29T01:30:00Z"), 120).tick("EURUSD");
        assertThat(t.status()).isEqualTo(TickStatus.INVALID);
        assertThat(t.reason()).contains("DST conversion refused").contains("GAP");
        assertThat(t.timeUtc()).isNull();
    }

    @Test
    void dstOverlapIsRefusedNotGuessed() {
        // 2026-10-25 03:30 wall happens twice in Europe/Athens.
        long raw = LocalDateTime.of(2026, 10, 25, 3, 30, 0).toEpochSecond(ZoneOffset.UTC);
        body.set(tickJson(raw, raw * 1000, "1.1", "1.2", BASIS));
        TickResponse t = service(Instant.parse("2026-10-25T01:30:00Z"), 120).tick("EURUSD");
        assertThat(t.status()).isEqualTo(TickStatus.INVALID);
        assertThat(t.reason()).contains("DST conversion refused").contains("OVERLAP");
    }

    @Test
    void invalidSymbolIsRejectedBeforeAnyRequest() {
        TickService s = service(NOW, 120);
        for (String bad : new String[]{"../admin", "EUR USD", "EURUSD?x=1", "", "A".repeat(33), "EUR/USD"}) {
            assertThatThrownBy(() -> s.tick(bad)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(requests).isEmpty();
    }

    @Test
    void invalidSettingsAreRejected() {
        assertThatThrownBy(() -> new TickService(client, BrokerTimeConverter.metaQuotesDemo(), Clock.systemUTC(), 0, 10))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void controllerWrapsTheVerdictAndRejectsBadSymbols() {
        TickController c = new TickController(service(NOW, 120));
        ResponseEntity<ApiResponse<TickResponse>> ok = c.tick("EURUSD");
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ok.getBody().success()).isTrue();
        assertThat(ok.getBody().data().status()).isEqualTo(TickStatus.FRESH);

        status.set(503);
        body.set("{}");
        ResponseEntity<ApiResponse<TickResponse>> down = c.tick("EURUSD");
        assertThat(down.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(down.getBody().data().status()).isEqualTo(TickStatus.UNAVAILABLE);

        assertThat(c.tick("../x").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
