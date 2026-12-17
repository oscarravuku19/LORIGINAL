package com.loriginal.lft.strategies.controller;

import com.loriginal.lft.common.ApiResponse;
import com.loriginal.lft.strategies.engine.Strategy;
import com.loriginal.lft.strategies.engine.StrategyDecision;
import com.loriginal.lft.strategies.engine.TimeframeRequirement;
import com.loriginal.lft.strategies.lifecycle.CandidateLifecycleService;
import com.loriginal.lft.strategies.lifecycle.TradeCandidate;
import com.loriginal.lft.strategies.scan.ScanReport;
import com.loriginal.lft.strategies.scan.StrategyScanService;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.Optional;

/** Strategy API. Scans evaluate completed MT5 bars; production scans also persist candidates and risk decisions. */
@RestController
@RequestMapping("/api/v1/strategies")
public class StrategyController {

    private final StrategyScanService scanService;
    private final CandidateLifecycleService lifecycle;

    /** Standalone constructor retained for isolated analysis-only tests. */
    public StrategyController(StrategyScanService scanService) {
        this(scanService, null);
    }

    @Autowired
    public StrategyController(StrategyScanService scanService, CandidateLifecycleService lifecycle) {
        this.scanService = scanService;
        this.lifecycle = lifecycle;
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
            String message = r.candidates().size() + " strategy candidates from " + r.symbols().size() + " instruments (analysis only; no orders).";
            if (lifecycle != null) {
                Strategy strategy = scanService.strategy(id);
                int created = 0, duplicates = 0, approved = 0, rejected = 0;
                for (StrategyDecision decision : r.candidates()) {
                    Optional<TradeCandidate> candidate = lifecycle.create(decision, strategy.parameters(), null);
                    if (candidate.isEmpty()) {
                        duplicates++;
                        continue;
                    }
                    created++;
                    TradeCandidate evaluated = lifecycle.evaluateRisk(candidate.get().id());
                    if (evaluated.state().name().equals("RISK_APPROVED")) approved++;
                    else rejected++;
                }
                message = "Scan complete: " + created + " candidates saved, " + duplicates
                        + " duplicate signals skipped, " + approved + " risk-approved, " + rejected
                        + " risk-rejected. No orders were sent.";
            }
            return ResponseEntity.ok(ApiResponse.success(message, r));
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
