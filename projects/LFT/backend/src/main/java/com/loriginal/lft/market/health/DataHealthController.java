package com.loriginal.lft.market.health;

import com.loriginal.lft.common.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** {@code GET /api/v1/market/data-health?symbols=EURUSD,USDCHF}: read-only live feed health. */
@RestController
@RequestMapping("/api/v1/market")
public class DataHealthController {

    private final DataHealthService service;

    public DataHealthController(DataHealthService service) {
        this.service = service;
    }

    @GetMapping("/data-health")
    public ResponseEntity<ApiResponse<DataHealthResponse>> dataHealth(
            @RequestParam(name = "symbols", required = false) List<String> symbols) {
        try {
            DataHealthResponse r = service.health(symbols);
            return ResponseEntity.ok(ApiResponse.success("Data health " + r.status() + ".", r));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error(e.getMessage()));
        }
    }
}
