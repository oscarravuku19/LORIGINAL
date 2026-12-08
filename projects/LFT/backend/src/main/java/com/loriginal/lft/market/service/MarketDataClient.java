package com.loriginal.lft.market.service;

import com.loriginal.lft.market.dto.PythonCandleDto;
import com.loriginal.lft.market.dto.PythonHistoricalSpreadDto;
import com.loriginal.lft.market.dto.PythonInstrumentDto;
import com.loriginal.lft.market.dto.PythonMt5StatusDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * HTTP client for the Python market-data service.
 *
 * <p>All methods return {@link Optional} or empty lists on failure.
 * The Java application continues to operate from its own database if
 * the Python service is unavailable.</p>
 *
 * <p>No MT5 credentials or account passwords are logged or returned.</p>
 */
@Service
public class MarketDataClient {

    private static final Logger log = LoggerFactory.getLogger(MarketDataClient.class);

    private final RestClient restClient;

    public MarketDataClient(
            @Value("${lft.market-data-service.url:http://localhost:8000}") String baseUrl,
            @Value("${lft.market-data-service.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${lft.market-data-service.read-timeout-ms:30000}") int readTimeoutMs
    ) {
        // HTTP/1.1 (uvicorn rejects the JDK client's h2c upgrade, see AnalyticsClient) and the
        // configured timeouts, which were previously read but not applied.
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));

        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();

        log.info("MarketDataClient configured: baseUrl={}, protocol=HTTP/1.1, connectTimeout={}ms, readTimeout={}ms",
                baseUrl, connectTimeoutMs, readTimeoutMs);
    }

    // ── Health ────────────────────────────────────────────────────────────────

    public boolean isHealthy() {
        try {
            var response = restClient.get()
                    .uri("/health")
                    .retrieve()
                    .toBodilessEntity();
            return response.getStatusCode().is2xxSuccessful();
        } catch (ResourceAccessException e) {
            log.debug("Python service unreachable: {}", e.getMessage());
            return false;
        } catch (RestClientException e) {
            log.warn("Python service health check failed: {}", e.getMessage());
            return false;
        }
    }

    // ── MT5 status ────────────────────────────────────────────────────────────

    public Optional<PythonMt5StatusDto> getMt5Status() {
        try {
            PythonMt5StatusDto status = restClient.get()
                    .uri("/mt5/status")
                    .retrieve()
                    .body(PythonMt5StatusDto.class);
            return Optional.ofNullable(status);
        } catch (RestClientException e) {
            log.warn("Failed to fetch MT5 status: {}", e.getMessage());
            return Optional.empty();
        }
    }

    // ── Instruments ───────────────────────────────────────────────────────────

    public List<PythonInstrumentDto> getInstruments() {
        try {
            List<PythonInstrumentDto> result = restClient.get()
                    .uri("/instruments")
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            return result != null ? result : List.of();
        } catch (RestClientException e) {
            log.warn("Failed to fetch instruments from Python service: {}", e.getMessage());
            return List.of();
        }
    }

    public Optional<PythonInstrumentDto> getInstrument(String symbol) {
        try {
            PythonInstrumentDto dto = restClient.get()
                    .uri("/instruments/{symbol}", symbol)
                    .retrieve()
                    .body(PythonInstrumentDto.class);
            return Optional.ofNullable(dto);
        } catch (RestClientException e) {
            log.warn("Failed to fetch instrument {}: {}", symbol, e.getMessage());
            return Optional.empty();
        }
    }

    // ── Candles ───────────────────────────────────────────────────────────────

    /**
     * Fetch candles by raw broker server time (S2 contract), ascending by {@code server_time_raw}.
     *
     * <ul>
     *   <li>{@code serverFrom} set: half-open raw window {@code [serverFrom, serverTo)}, the FIRST
     *       {@code limit} bars (forward). {@code serverTo} null means up to MT5's current bar.</li>
     *   <li>{@code serverFrom} null: the most recent {@code limit} bars.</li>
     * </ul>
     *
     * <p>Only integer raw bounds are sent; no datetimes, so no time zone can be applied on the way.
     * Unlike the other methods, failures are NOT turned into an empty list: an outage must never
     * look like "no data", or callers would advance past data they never received.</p>
     *
     * @throws MarketDataException if the service is unreachable or answers with a non-2xx status
     */
    public List<PythonCandleDto> getCandlesByServerTime(
            String brokerSymbol, String timeframe, Long serverFrom, Long serverTo, int limit) {
        if (serverTo != null && serverFrom == null) {
            throw new IllegalArgumentException("serverTo requires serverFrom.");
        }
        UriComponentsBuilder ub = UriComponentsBuilder
                .fromPath("/candles/{symbol}")
                .queryParam("timeframe", timeframe)
                .queryParam("limit", limit);
        if (serverFrom != null) ub.queryParam("server_from", serverFrom);
        if (serverTo != null)   ub.queryParam("server_to", serverTo);
        String uri = ub.buildAndExpand(brokerSymbol).toUriString();

        log.debug("Requesting candles: {}", uri);
        try {
            List<PythonCandleDto> result = restClient.get()
                    .uri(uri)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            List<PythonCandleDto> candles = result != null ? result : List.of();
            log.debug("Python service returned {} candles for {} {}", candles.size(), brokerSymbol, timeframe);
            return candles;
        } catch (RestClientResponseException e) {
            throw new MarketDataException("Python service rejected " + uri + ": HTTP "
                    + e.getStatusCode().value() + " " + e.getResponseBodyAsString(StandardCharsets.UTF_8), e);
        } catch (RestClientException e) {
            throw new MarketDataException("Python service unavailable for " + uri + ": " + e.getMessage(), e);
        }
    }
    // ── Historical tick spreads ──────────────────────────────────────────────

    /**
     * Read persisted per-bar tick spread aggregates. This endpoint is read-only
     * and does not contact MT5; missing rows remain missing and are never
     * synthesized from candle spreads.
     */
    public List<PythonHistoricalSpreadDto> getHistoricalSpreads(
            String brokerSymbol, String timeframe, long serverFrom, long serverTo) {
        String uri = UriComponentsBuilder.fromPath("/mt5/historical-spreads")
                .queryParam("symbol", brokerSymbol)
                .queryParam("timeframe", timeframe)
                .queryParam("server_from", serverFrom)
                .queryParam("server_to", serverTo)
                .build().encode().toUriString();
        try {
            List<PythonHistoricalSpreadDto> result = restClient.get().uri(uri).retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            return result != null ? result : List.of();
        } catch (RestClientResponseException e) {
            throw new MarketDataException("Python service rejected " + uri + ": HTTP "
                    + e.getStatusCode().value() + " " + e.getResponseBodyAsString(StandardCharsets.UTF_8), e);
        } catch (RestClientException e) {
            throw new MarketDataException("Python service unavailable for " + uri + ": " + e.getMessage(), e);
        }
    }

}
