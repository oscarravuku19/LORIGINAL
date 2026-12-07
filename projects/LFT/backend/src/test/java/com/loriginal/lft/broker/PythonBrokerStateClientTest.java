package com.loriginal.lft.broker;

import com.loriginal.lft.broker.BrokerStateProvider.BrokerUnavailableException;
import com.loriginal.lft.market.time.BrokerTimeConverter;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What {@link PythonBrokerStateClient} sends and how it maps the Python wire format (local stub server, SYNTHETIC data). */
class PythonBrokerStateClientTest {

    private static final BrokerTimeConverter TIME = BrokerTimeConverter.metaQuotesDemo();

    private HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final AtomicReference<String> protocol = new AtomicReference<>();
    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicReference<String> body = new AtomicReference<>("{}");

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

    private PythonBrokerStateClient client() {
        return new PythonBrokerStateClient("http://127.0.0.1:" + server.getAddress().getPort(), 1000, 3000, TIME);
    }

    @Test
    void mapsAccountFromSnakeCaseWithDecimalStrings() {
        body.set("""
                {"login":116728040,"server":"MetaQuotes-Demo","company":"MetaQuotes Ltd.","currency":"USD",
                 "balance":"10000.50","equity":"9987.25","margin":"0.00","margin_free":"9987.25","margin_level":null,
                 "leverage":100,"trade_mode":"DEMO","trade_allowed":true,"trade_expert":true,"unknown_field":1}
                """);
        BrokerAccount a = client().account();

        assertThat(requests).containsExactly("GET /account");
        assertThat(protocol.get()).isEqualTo("HTTP/1.1");
        assertThat(a.login()).isEqualTo(116728040L);
        assertThat(a.balance()).isEqualByComparingTo("10000.50");
        assertThat(a.equity()).isEqualByComparingTo("9987.25");
        assertThat(a.marginFree()).isEqualByComparingTo("9987.25");
        assertThat(a.marginLevel()).isNull();
        assertThat(a.tradeMode()).isEqualTo("DEMO");
        assertThat(a.tradeAllowed()).isTrue();
    }

    @Test
    void mapsSymbolSpecIncludingNulls() {
        body.set("""
                {"symbol":"EURUSD","digits":5,"point":"0.00001","trade_tick_size":"0.00001","trade_tick_value":"1.0",
                 "trade_tick_value_profit":"1.0","trade_tick_value_loss":null,"trade_contract_size":"100000",
                 "volume_min":"0.01","volume_max":"100.0","volume_step":"0.01","currency_base":"EUR",
                 "currency_profit":"USD","currency_margin":"EUR","stops_level":0,"freeze_level":0,"spread_points":10,
                 "trade_mode":"FULL","filling_mode":2,"bid":"1.10000","ask":"1.10010","tick_time_msc":1796810400123}
                """);
        SymbolSpec s = client().symbolSpec("EURUSD");

        assertThat(requests).containsExactly("GET /symbols/EURUSD/spec");
        assertThat(s.digits()).isEqualTo(5);
        assertThat(s.tradeTickSize()).isEqualByComparingTo("0.00001");
        assertThat(s.tradeTickValueLoss()).isNull();
        assertThat(s.tradeTickValue()).isEqualByComparingTo("1.0");
        assertThat(s.volumeStep()).isEqualByComparingTo("0.01");
        assertThat(s.currencyBase()).isEqualTo("EUR");
        assertThat(s.tradeMode()).isEqualTo("FULL");
        assertThat(s.tickTimeMsc()).isEqualTo(1796810400123L);
    }

    @Test
    void mapsPositions() {
        body.set("""
                [{"ticket":55,"identifier":55,"symbol":"EURUSD","type":"BUY","volume":"0.10","price_open":"1.10000",
                  "sl":"1.09800","tp":"1.10400","price_current":"1.10050","profit":"5.00","swap":"-0.10",
                  "time_raw":1796800000,"time_msc":1796800000000,"magic":7,"comment":"LFT abc"}]
                """);
        List<BrokerPosition> p = client().positions();

        assertThat(requests).containsExactly("GET /positions");
        assertThat(p).singleElement().satisfies(x -> {
            assertThat(x.ticket()).isEqualTo(55L);
            assertThat(x.type()).isEqualTo("BUY");
            assertThat(x.priceOpen()).isEqualByComparingTo("1.10000");
            assertThat(x.sl()).isEqualByComparingTo("1.09800");
            assertThat(x.hasStopLoss()).isTrue();
            assertThat(x.swap()).isEqualByComparingTo("-0.10");
            assertThat(x.timeRaw()).isEqualTo(1796800000L);
        });
    }

    @Test
    void dealsUseIntegerRawServerBoundsFromUtc() {
        body.set("""
                [{"ticket":9,"order":8,"position_id":55,"symbol":"EURUSD","type":"SELL","entry":"OUT","volume":"0.10",
                  "price":"1.10100","profit":"10.00","commission":"-0.70","swap":"0","fee":"0",
                  "time_raw":1796800100,"time_msc":1796800100500,"magic":7,"comment":"x"}]
                """);
        Instant from = Instant.parse("2026-12-09T00:00:00Z");
        Instant to = Instant.parse("2026-12-09T11:00:00Z");
        List<BrokerDeal> deals = client().deals(from, to);

        long rawFrom = TIME.toServerWallSeconds(from);
        long rawTo = TIME.toServerWallSeconds(to);
        assertThat(rawFrom).isEqualTo(from.getEpochSecond() + 2 * 3600);   // winter: EET = UTC+2
        assertThat(requests).containsExactly("GET /history/deals?server_from=" + rawFrom + "&server_to=" + rawTo);
        assertThat(deals).singleElement().satisfies(x -> {
            assertThat(x.positionId()).isEqualTo(55L);
            assertThat(x.entry()).isEqualTo("OUT");
            assertThat(x.commission()).isEqualByComparingTo("-0.70");
            assertThat(x.timeRaw()).isEqualTo(1796800100L);
        });
    }

    @Test
    void emptyListsAreValid() {
        body.set("[]");
        assertThat(client().positions()).isEmpty();
        assertThat(client().deals(Instant.parse("2026-12-09T00:00:00Z"), Instant.parse("2026-12-09T01:00:00Z"))).isEmpty();
    }

    @Test
    void onlyGetRequestsAreEverSent() {
        body.set("[]");
        PythonBrokerStateClient c = client();
        c.positions();
        c.deals(Instant.parse("2026-12-09T00:00:00Z"), Instant.parse("2026-12-09T01:00:00Z"));
        body.set("""
                {"login":1,"server":"s","company":"c","currency":"USD","balance":"1","equity":"1","margin":"0",
                 "margin_free":"1","margin_level":null,"leverage":100,"trade_mode":"DEMO","trade_allowed":true,
                 "trade_expert":true}
                """);
        c.account();
        assertThat(requests).allMatch(r -> r.startsWith("GET "));
        assertThat(requests).noneMatch(r -> r.contains("execution"));
    }

    @Test
    void serverErrorsAreUnavailable() {
        status.set(503);
        body.set("{\"detail\":\"MT5 unavailable\"}");
        assertThatThrownBy(() -> client().account()).isInstanceOf(BrokerUnavailableException.class).hasMessageContaining("503");
        assertThatThrownBy(() -> client().positions()).isInstanceOf(BrokerUnavailableException.class);
        assertThatThrownBy(() -> client().deals(Instant.parse("2026-12-09T00:00:00Z"), Instant.parse("2026-12-09T01:00:00Z")))
                .isInstanceOf(BrokerUnavailableException.class);
        assertThatThrownBy(() -> client().symbolSpec("EURUSD")).isInstanceOf(BrokerUnavailableException.class)
                .isNotInstanceOf(UnknownSymbolException.class);
    }

    @Test
    void unknownSymbolIs404Subtype() {
        status.set(404);
        body.set("{\"detail\":\"unknown\"}");
        assertThatThrownBy(() -> client().symbolSpec("NOPE")).isInstanceOf(UnknownSymbolException.class);
    }

    @Test
    void unparsableBodiesAreUnavailable() {
        body.set("<html>not json</html>");
        assertThatThrownBy(() -> client().account()).isInstanceOf(BrokerUnavailableException.class);
        assertThatThrownBy(() -> client().positions()).isInstanceOf(BrokerUnavailableException.class);
        body.set("{\"login\":\"abc\",\"leverage\":\"x\"}");
        assertThatThrownBy(() -> client().account()).isInstanceOf(BrokerUnavailableException.class);
        body.set("{\"trade_tick_size\":\"abc\"}");
        assertThatThrownBy(() -> client().symbolSpec("EURUSD")).isInstanceOf(BrokerUnavailableException.class);
    }

    @Test
    void emptyBodiesAreUnavailable() {
        body.set("null");
        assertThatThrownBy(() -> client().account()).isInstanceOf(BrokerUnavailableException.class);
        assertThatThrownBy(() -> client().positions()).isInstanceOf(BrokerUnavailableException.class);
    }

    @Test
    void connectionRefusedIsUnavailable() throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        PythonBrokerStateClient dead = new PythonBrokerStateClient("http://127.0.0.1:" + port, 500, 500, TIME);
        assertThatThrownBy(dead::account).isInstanceOf(BrokerUnavailableException.class);
        assertThatThrownBy(dead::positions).isInstanceOf(BrokerUnavailableException.class);
    }

    @Test
    void invalidArgumentsDoNotReachTheNetwork() {
        PythonBrokerStateClient c = client();
        assertThatThrownBy(() -> c.symbolSpec("EUR/USD")).isInstanceOf(BrokerUnavailableException.class);
        assertThatThrownBy(() -> c.symbolSpec("../account")).isInstanceOf(BrokerUnavailableException.class);
        assertThatThrownBy(() -> c.symbolSpec(null)).isInstanceOf(BrokerUnavailableException.class);
        Instant t = Instant.parse("2026-12-09T00:00:00Z");
        assertThatThrownBy(() -> c.deals(t, t)).isInstanceOf(BrokerUnavailableException.class);
        assertThatThrownBy(() -> c.deals(null, t)).isInstanceOf(BrokerUnavailableException.class);
        assertThat(requests).isEmpty();
    }
}
