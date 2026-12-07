package com.loriginal.lft.risk;

import com.loriginal.lft.broker.BrokerStateProvider;
import com.loriginal.lft.common.ApiResponse;
import com.loriginal.lft.risk.api.RiskDecision;
import com.loriginal.lft.risk.api.RiskGateway;
import com.loriginal.lft.risk.api.TradeIntent;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Risk API (JWT required). Read-only and dry-run: nothing is persisted and no order is placed.
 *
 * <ul>
 *   <li>{@code GET  /api/v1/risk/config}</li>
 *   <li>{@code GET  /api/v1/risk/exposure} (503 when the broker state is unavailable)</li>
 *   <li>{@code POST /api/v1/risk/evaluate} body = TradeIntent; always 200 with APPROVED or REJECTED</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/risk")
public class RiskController {

    private final RiskParameters parameters;
    private final RiskExposureService exposureService;
    private final RiskGateway gateway;

    public RiskController(RiskParameters parameters, RiskExposureService exposureService, RiskGateway gateway) {
        this.parameters = parameters;
        this.exposureService = exposureService;
        this.gateway = gateway;
    }

    @GetMapping("/config")
    public ResponseEntity<ApiResponse<RiskParameters>> config() {
        return ResponseEntity.ok(ApiResponse.success("Effective risk parameters (demo proposals, not proven optimal).", parameters));
    }

    @GetMapping("/exposure")
    public ResponseEntity<ApiResponse<RiskExposureService.Exposure>> exposure() {
        return ResponseEntity.ok(ApiResponse.success("Current exposure.", exposureService.exposure()));
    }

    @PostMapping("/evaluate")
    public ResponseEntity<ApiResponse<RiskDecision>> evaluate(@RequestBody TradeIntent intent) {
        RiskDecision d = gateway.evaluate(intent);
        return ResponseEntity.ok(ApiResponse.success(
                d.outcome() + " (dry run: nothing stored, no order placed).", d));
    }

    @ExceptionHandler({BrokerStateProvider.BrokerUnavailableException.class, IllegalStateException.class})
    public ResponseEntity<ApiResponse<Void>> unavailable(RuntimeException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ApiResponse.error("Broker state unavailable: " + e.getMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, IllegalArgumentException.class})
    public ResponseEntity<ApiResponse<Void>> badBody(Exception e) {
        return ResponseEntity.badRequest().body(ApiResponse.error("Invalid trade intent (symbol and side are required)."));
    }
}
