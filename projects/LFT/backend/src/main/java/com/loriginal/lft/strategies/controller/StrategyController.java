package com.loriginal.lft.strategies.controller;

import com.loriginal.lft.common.ApiResponse;
import com.loriginal.lft.strategies.engine.Strategy;
import com.loriginal.lft.strategies.engine.StrategyDecision;
import com.loriginal.lft.strategies.engine.TimeframeRequirement;
import com.loriginal.lft.strategies.scan.ScanReport;
import com.loriginal.lft.strategies.scan.StrategyScanService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Strategy Engine V1 API (JWT required, like every non-auth endpoint).
 *
 * <p>Analysis only. These endpoints read live completed bars from the Python/MT5 service and return
 * explainable decisions. They write nothing to the database and place no orders.</p>
 *
 * <ul>
 *   <li>{@code GET  /api/v1/strategies} — strategies, parameters, default symbols, last scan summary</li>
 *   <li>{@code POST /api/v1/strategies/{id}/scan} — scan {@code {"symbols":[...]}} (or the defaults)</li>
 *   <li>{@code GET  /api/v1/strategies/{id}/scan/latest} — latest scan report (in memory)</li>
 *   <li>{@code GET  /api/v1/strategies/{id}/evaluate/{symbol}} — evaluate one symbol now (not stored)</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/strategies")
public class StrategyController {

    private final StrategyScanService scanService;

    public StrategyController(StrategyScanService scanService) {
        this.scanService = scanService;
    }

    public record StrategyInfo(String id, String name, String version, String description, String signalTimeframe,
                               List<TimeframeRequirement> requirements, Map<String, Object> parameters,
                               List<String> defaultSymbols, Instant lastAnalysisAt, Map<String, Long> lastStatusCounts,
                               boolean executionEnabled) {
    }

    public record ScanRequest(List<String> symbols) {
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<StrategyInfo>>> list() {
        List<StrategyInfo> out = scanService.strategies().stream().map(this::info).toList();
        return ResponseEntity.ok(ApiResponse.success(out.size() + " strategies.", out));
    }

    @PostMapping("/{id}/scan")
    public ResponseEntity<ApiResponse<ScanReport>> scan(@PathVariable String id, @RequestBody(required = false) ScanRequest body) {
        try {
            ScanReport r = scanService.scan(id, body != null ? body.symbols() : null);
            return ResponseEntity.ok(ApiResponse.success(r.candidates().size() + " candidates from " + r.symbols().size()
                    + " instruments (analysis only, no orders).", r));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error(e.getMessage()));
        }
    }

    @GetMapping("/{id}/scan/latest")
    public ResponseEntity<ApiResponse<ScanReport>> latest(@PathVariable String id) {
        try {
            return scanService.latest(id)
                    .map(r -> ResponseEntity.ok(ApiResponse.success("Latest scan.", r)))
                    .orElse(ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error("No scan has run yet for " + id + ".")));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(e.getMessage()));
        }
    }

    @GetMapping("/{id}/evaluate/{symbol}")
    public ResponseEntity<ApiResponse<StrategyDecision>> evaluate(@PathVariable String id, @PathVariable String symbol) {
        try {
            StrategyDecision d = scanService.evaluate(id, symbol);
            return ResponseEntity.ok(ApiResponse.success(d.status() + " " + d.direction(), d));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error(e.getMessage()));
        }
    }

    private StrategyInfo info(Strategy s) {
        var last = scanService.latest(s.id());
        return new StrategyInfo(s.id(), s.name(), s.version(), s.description(), s.signalTimeframe(), s.requirements(),
                s.parameters(), scanService.defaultSymbols(), last.map(ScanReport::completedAt).orElse(null),
                last.map(ScanReport::statusCounts).orElse(Map.of()), false);
    }
}
