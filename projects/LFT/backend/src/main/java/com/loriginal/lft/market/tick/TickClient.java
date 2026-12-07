package com.loriginal.lft.market.tick;

import com.loriginal.lft.market.dto.PythonTickDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Pattern;

/**
 * Read-only client for {@code GET /ticks/{symbol}} of the Python market-data service.
 *
 * <p>Own {@link RestClient} (HTTP/1.1, because uvicorn rejects the JDK client's h2c upgrade) with
 * short timeouts: a tick is only useful when it is current. Failures are never turned into a tick;
 * they raise {@link TickUnavailableException}.</p>
 */
@Service
public class TickClient {

    private static final Logger log = LoggerFactory.getLogger(TickClient.class);

    /** Broker symbol names: letters, digits and a few separators. Rejects anything that could alter the URL. */
    public static final Pattern SYMBOL = Pattern.compile("^[A-Za-z0-9._#&-]{1,32}$");

    private final RestClient restClient;

    public TickClient(
            @Value("${lft.market-data-service.url:http://localhost:8000}") String baseUrl,
            @Value("${lft.market.tick.connect-timeout-ms:2000}") int connectTimeoutMs,
            @Value("${lft.market.tick.read-timeout-ms:3000}") int readTimeoutMs) {
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
        log.info("TickClient configured: baseUrl={}, HTTP/1.1, connectTimeout={}ms, readTimeout={}ms",
                baseUrl, connectTimeoutMs, readTimeoutMs);
    }

    /**
     * @throws IllegalArgumentException if the symbol is not a plausible broker symbol
     * @throws TickUnavailableException on any transport error, non-2xx status or empty body
     */
    public PythonTickDto fetch(String symbol) {
        if (symbol == null || !SYMBOL.matcher(symbol).matches()) {
            throw new IllegalArgumentException("Invalid symbol.");
        }
        try {
            PythonTickDto dto = restClient.get().uri("/ticks/{symbol}", symbol).retrieve().body(PythonTickDto.class);
            if (dto == null) {
                throw new TickUnavailableException("Python service returned an empty tick for " + symbol);
            }
            return dto;
        } catch (RestClientResponseException e) {
            throw new TickUnavailableException("Python service answered HTTP " + e.getStatusCode().value()
                    + " for tick " + symbol + ": " + abbreviate(e.getResponseBodyAsString(StandardCharsets.UTF_8)), e);
        } catch (RestClientException e) {
            throw new TickUnavailableException("Python service unavailable for tick " + symbol + ": " + e.getMessage(), e);
        }
    }

    private static String abbreviate(String s) {
        if (s == null) return "";
        return s.length() <= 200 ? s : s.substring(0, 200) + "...";
    }
}
