package com.loriginal.lft.market.service;

import com.loriginal.lft.market.dto.PythonCandleDto;
import com.loriginal.lft.market.dto.PythonInstrumentDto;
import com.loriginal.lft.market.dto.PythonMt5StatusDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Instant;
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
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .defaultHeaders(h -> h.setContentType(MediaType.APPLICATION_JSON))
                .build();

        log.info("MarketDataClient configured: baseUrl={}, connectTimeout={}ms, readTimeout={}ms",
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
     * Fetch historical candles from the Python service.
     *
     * <p>URI query parameters are built with {@link UriComponentsBuilder} to
     * ensure ISO-8601 timestamp values are correctly URL-encoded.</p>
     *
     * @param brokerSymbol broker-specific symbol (e.g. "EURUSD")
     * @param timeframe    timeframe label (e.g. "H1")
     * @param from         start time inclusive, or null for most-recent N
     * @param to           end time inclusive, or null for now
     * @param limit        maximum candles (capped by Python service config)
     * @return list of candle DTOs, empty on any failure
     */
    public List<PythonCandleDto> getCandles(
            String brokerSymbol, String timeframe, Instant from, Instant to, int limit) {
        try {
            UriComponentsBuilder ub = UriComponentsBuilder
                    .fromPath("/candles/{symbol}")
                    .queryParam("timeframe", timeframe)
                    .queryParam("limit", limit);

            if (from != null) ub.queryParam("from", from.toString());
            if (to != null)   ub.queryParam("to", to.toString());

            String uri = ub.buildAndExpand(brokerSymbol).toUriString();

            log.debug("Requesting candles: {}", uri);

            List<PythonCandleDto> result = restClient.get()
                    .uri(uri)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});

            List<PythonCandleDto> candles = result != null ? result : List.of();
            log.debug("Python service returned {} candles for {} {}", candles.size(), brokerSymbol, timeframe);
            return candles;

        } catch (RestClientException e) {
            log.warn("Failed to fetch candles for {} {} from Python service: {}",
                    brokerSymbol, timeframe, e.getMessage());
            return List.of();
        }
    }
}
