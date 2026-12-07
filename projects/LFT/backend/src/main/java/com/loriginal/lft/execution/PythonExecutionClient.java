package com.loriginal.lft.execution;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Client for the restricted Python execution endpoints (contract section 4). The token is sent only in the
 * X-LFT-Execution-Token header and never logged. A 403 is a definitive "not sent" (BLOCKED); a transport
 * failure on POST is UNCERTAIN (the order may or may not exist) and must be resolved by lookup.
 */
@Component
public class PythonExecutionClient {

    private final RestClient rest;
    private final JsonMapper json;

    public PythonExecutionClient(@Value("${lft.market-data-service.url:http://localhost:8000}") String baseUrl,
                                 @Value("${lft.execution.read-timeout-ms:20000}") int readTimeoutMs, JsonMapper json) {
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).build();
        JdkClientHttpRequestFactory f = new JdkClientHttpRequestFactory(http);
        f.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        this.rest = RestClient.builder().baseUrl(baseUrl).requestFactory(f).build();
        this.json = json;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ExecutionResult(
            @JsonProperty("client_order_id") String clientOrderId,
            @JsonProperty("status") String status,
            @JsonProperty("retcode") Integer retcode,
            @JsonProperty("retcode_name") String retcodeName,
            @JsonProperty("broker_comment") String brokerComment,
            @JsonProperty("order") Long order,
            @JsonProperty("deal") Long deal,
            @JsonProperty("position_ticket") Long positionTicket,
            @JsonProperty("volume_requested") BigDecimal volumeRequested,
            @JsonProperty("volume_filled") BigDecimal volumeFilled,
            @JsonProperty("price") BigDecimal price,
            @JsonProperty("sl_on_position") BigDecimal slOnPosition,
            @JsonProperty("tp_on_position") BigDecimal tpOnPosition,
            @JsonProperty("protection_verified") Boolean protectionVerified,
            @JsonProperty("server_time_raw") Long serverTimeRaw,
            @JsonProperty("details") List<String> details
    ) {
        public static ExecutionResult local(String clientOrderId, String status, String detail) {
            return new ExecutionResult(clientOrderId, status, null, null, null, null, null, null, null, null, null, null, null,
                    false, null, List.of(detail));
        }
    }

    public ExecutionResult send(Map<String, Object> orderRequest, String token) {
        String id = String.valueOf(orderRequest.get("client_order_id"));
        try {
            return rest.post().uri("/execution/orders").contentType(MediaType.APPLICATION_JSON)
                    .header("X-LFT-Execution-Token", token).body(orderRequest).retrieve().body(ExecutionResult.class);
        } catch (RestClientResponseException e) {
            int code = e.getStatusCode().value();
            String body = e.getResponseBodyAsString(StandardCharsets.UTF_8);
            // 403/422: the Python service refused before any MT5 trade call. 5xx after the guards: state unknown.
            String status = code == 403 || code == 422 || code == 400 ? "BLOCKED" : "UNCERTAIN";
            return ExecutionResult.local(id, status, "HTTP " + code + ": " + truncate(body));
        } catch (ResourceAccessException e) {
            return ExecutionResult.local(id, "UNCERTAIN", "Transport failure after sending: " + e.getMessage());
        } catch (RuntimeException e) {
            return ExecutionResult.local(id, "UNCERTAIN", "Client error: " + e.getMessage());
        }
    }

    public ExecutionResult lookup(String clientOrderId, String token) {
        return rest.get().uri("/execution/orders/{id}", clientOrderId).header("X-LFT-Execution-Token", token)
                .retrieve().body(ExecutionResult.class);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> status() {
        return rest.get().uri("/execution/status").retrieve().body(Map.class);
    }

    private static String truncate(String s) {
        return s == null ? "" : s.length() > 500 ? s.substring(0, 500) + "…" : s;
    }
}
