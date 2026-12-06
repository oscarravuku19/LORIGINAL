package com.loriginal.lft.analytics.service;

import com.loriginal.lft.analytics.dto.PythonAnalysisRequest;
import com.loriginal.lft.analytics.dto.PythonAnalysisResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;

/**
 * HTTP client for the Python market analysis endpoint.
 *
 * <p>The JDK {@link HttpClient} behind {@link RestClient} defaults to HTTP/2 and
 * attempts an {@code Upgrade: h2c} handshake on cleartext connections. uvicorn
 * (the Python server) does not support that upgrade and logs
 * "Unsupported upgrade request"; for POST requests the body is lost and FastAPI
 * answers HTTP 422 {@code {"loc":["body"],"type":"missing"}}. This client therefore
 * forces HTTP/1.1.</p>
 *
 * <p>Error handling distinguishes:</p>
 * <ul>
 *   <li>Connection failure → {@link Optional#empty()}.</li>
 *   <li>HTTP 422 → logs the Pydantic error body, throws {@link IllegalArgumentException}.</li>
 *   <li>Other non-2xx → logs the body, throws {@link IllegalStateException}.</li>
 * </ul>
 */
@Service
public class AnalyticsClient {

    private static final Logger log = LoggerFactory.getLogger(AnalyticsClient.class);

    private final RestClient restClient;

    public AnalyticsClient(
            @Value("${lft.market-data-service.url:http://localhost:8000}") String baseUrl,
            @Value("${lft.market-data-service.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${lft.market-data-service.read-timeout-ms:30000}") int readTimeoutMs
    ) {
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

        log.info("AnalyticsClient configured: baseUrl={} protocol=HTTP/1.1 connectTimeout={}ms readTimeout={}ms",
                baseUrl, connectTimeoutMs, readTimeoutMs);
    }

    /**
     * Send OHLCV bars to Python for analysis and return the full result.
     *
     * @throws IllegalArgumentException if Python returns HTTP 422
     * @throws IllegalStateException    if Python returns another non-2xx or an unexpected error
     */
    public Optional<PythonAnalysisResponse> computeAnalysis(PythonAnalysisRequest request) {
        log.info("Sending analysis request to Python: symbol={} timeframe={} bars={}",
                request.symbol(), request.timeframe(), request.bars().size());

        try {
            PythonAnalysisResponse response = restClient.post()
                    .uri("/analysis/compute")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (req, resp) -> {
                        String body = new String(resp.getBody().readAllBytes(), StandardCharsets.UTF_8);
                        int status = resp.getStatusCode().value();

                        if (status == 422) {
                            log.error(
                                    "Python analysis service rejected the request (HTTP 422) "
                                    + "for {}/{} with {} bars. Pydantic validation error: {}",
                                    request.symbol(), request.timeframe(),
                                    request.bars().size(), body);
                            throw new IllegalArgumentException(
                                    "Python service rejected the analysis request (HTTP 422). "
                                    + "Validation error: " + truncate(body, 500));
                        }

                        log.error("Python analysis service returned HTTP {} for {}/{}: {}",
                                status, request.symbol(), request.timeframe(), body);
                        throw new IllegalStateException(
                                "Python analysis service returned HTTP " + status
                                + ": " + truncate(body, 300));
                    })
                    .body(PythonAnalysisResponse.class);

            return Optional.ofNullable(response);

        } catch (ResourceAccessException e) {
            log.warn("Python analysis service unreachable for {}/{}: {}",
                    request.symbol(), request.timeframe(), e.getMessage());
            return Optional.empty();

        } catch (IllegalArgumentException | IllegalStateException e) {
            throw e;

        } catch (RestClientException e) {
            log.error("Unexpected error calling Python analysis service for {}/{}: {}",
                    request.symbol(), request.timeframe(), e.getMessage(), e);
            throw new IllegalStateException(
                    "Unexpected error from Python analysis service: " + e.getMessage(), e);
        }
    }

    private static String truncate(String s, int maxLen) {
        if (s == null) return "(no body)";
        return s.length() <= maxLen ? s : s.substring(0, maxLen) + "…";
    }
}
