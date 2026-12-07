package com.loriginal.lft.broker;

import com.loriginal.lft.market.time.BrokerTimeConverter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Read-only broker state from the Python service ({@code GET /account}, {@code /symbols/{s}/spec},
 * {@code /positions}, {@code /history/deals}). Never calls an order or execution endpoint.
 *
 * <p>Any connection, HTTP-status or parsing problem becomes a {@link BrokerUnavailableException}
 * (a 404 on the spec becomes {@link UnknownSymbolException}); callers must fail closed.</p>
 */
@Service
public class PythonBrokerStateClient implements BrokerStateProvider {

    private static final Logger log = LoggerFactory.getLogger(PythonBrokerStateClient.class);
    private static final Pattern SYMBOL = Pattern.compile("[A-Za-z0-9._#&-]{1,32}");

    private final RestClient restClient;
    private final BrokerTimeConverter timeConverter;

    public PythonBrokerStateClient(
            @Value("${lft.market-data-service.url:http://localhost:8000}") String baseUrl,
            @Value("${lft.market-data-service.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${lft.broker.read-timeout-ms:10000}") int readTimeoutMs,
            BrokerTimeConverter timeConverter) {
        // HTTP/1.1: uvicorn rejects the JDK client's h2c upgrade (see AnalyticsClient).
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
        this.timeConverter = timeConverter;
        log.info("PythonBrokerStateClient configured: baseUrl={}, connectTimeout={}ms, readTimeout={}ms",
                baseUrl, connectTimeoutMs, readTimeoutMs);
    }

    @Override
    public BrokerAccount account() {
        return required(get("/account", BrokerAccount.class, null), "/account");
    }

    @Override
    public SymbolSpec symbolSpec(String symbol) {
        if (symbol == null || !SYMBOL.matcher(symbol).matches()) {
            throw new BrokerUnavailableException("Invalid symbol name");
        }
        return required(get("/symbols/{symbol}/spec", SymbolSpec.class, symbol), "/symbols/{symbol}/spec");
    }

    @Override
    public List<BrokerPosition> positions() {
        List<BrokerPosition> list = getList("/positions", new ParameterizedTypeReference<List<BrokerPosition>>() { });
        list.forEach(p -> required(p, "/positions element"));
        return list;
    }

    @Override
    public List<BrokerDeal> deals(Instant fromUtc, Instant toUtc) {
        if (fromUtc == null || toUtc == null || !fromUtc.isBefore(toUtc)) {
            throw new BrokerUnavailableException("Invalid deals window");
        }
        long from;
        long to;
        try {
            from = timeConverter.toServerWallSeconds(fromUtc);
            to = timeConverter.toServerWallSeconds(toUtc);
        } catch (RuntimeException e) {
            throw new BrokerUnavailableException("Cannot convert deals window to broker time", e);
        }
        List<BrokerDeal> list;
        try {
            list = restClient.get()
                    .uri(b -> b.path("/history/deals").queryParam("server_from", from).queryParam("server_to", to).build())
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<BrokerDeal>>() { });
        } catch (RuntimeException e) {
            throw translate("/history/deals", e, null);
        }
        if (list == null) {
            throw new BrokerUnavailableException("Empty response from /history/deals");
        }
        list.forEach(d -> required(d, "/history/deals element"));
        return list;
    }

    private <T> T get(String path, Class<T> type, String symbol) {
        try {
            var spec = restClient.get();
            return symbol == null ? spec.uri(path).retrieve().body(type)
                    : spec.uri(path, symbol).retrieve().body(type);
        } catch (RuntimeException e) {
            throw translate(path, e, symbol);
        }
    }

    private <T> List<T> getList(String path, ParameterizedTypeReference<List<T>> type) {
        try {
            List<T> body = restClient.get().uri(path).retrieve().body(type);
            if (body == null) {
                throw new BrokerUnavailableException("Empty response from " + path);
            }
            return body;
        } catch (BrokerUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            throw translate(path, e, null);
        }
    }

    private static <T> T required(T value, String what) {
        if (value == null) {
            throw new BrokerUnavailableException("Empty response from " + what);
        }
        return value;
    }

    private BrokerUnavailableException translate(String path, RuntimeException e, String symbol) {
        if (e instanceof BrokerUnavailableException b) {
            return b;
        }
        if (e instanceof RestClientResponseException r) {
            HttpStatusCode code = r.getStatusCode();
            if (code.value() == 404 && symbol != null) {
                return new UnknownSymbolException(symbol);
            }
            log.warn("Broker state request {} failed with HTTP {}", path, code.value());
            return new BrokerUnavailableException("Python service returned HTTP " + code.value() + " for " + path, e);
        }
        log.warn("Broker state request {} failed: {}", path, e.getClass().getSimpleName());
        return new BrokerUnavailableException("Python service request failed for " + path + ": "
                + e.getClass().getSimpleName(), e);
    }
}
