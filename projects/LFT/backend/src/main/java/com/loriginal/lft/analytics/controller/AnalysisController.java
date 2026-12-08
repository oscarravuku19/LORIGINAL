package com.loriginal.lft.analytics.controller;

import com.loriginal.lft.analytics.dto.AnalysisRequest;
import com.loriginal.lft.analytics.dto.FairValueGapResponse;
import com.loriginal.lft.analytics.dto.LiquidityZoneResponse;
import com.loriginal.lft.analytics.dto.AnalysisResponse;
import com.loriginal.lft.analytics.dto.IndicatorResultResponse;
import com.loriginal.lft.analytics.dto.MarketClassificationResponse;
import com.loriginal.lft.analytics.dto.SupportResistanceLevelResponse;
import com.loriginal.lft.analytics.dto.SwingPointResponse;
import com.loriginal.lft.analytics.dto.StructureEventResponse;
import com.loriginal.lft.analytics.service.AnalysisService;
import com.loriginal.lft.common.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/**
 * Market analysis REST endpoints.
 *
 * <p>All endpoints require JWT authentication. No trade execution.</p>
 *
 * <h2>Workflow</h2>
 * <pre>
 *   POST /api/v1/analysis/compute   — run analysis and persist results
 *   GET  /api/v1/analysis/{symbol}/indicators
 *   GET  /api/v1/analysis/{symbol}/classifications
 *   GET  /api/v1/analysis/{symbol}/swings
 *   GET  /api/v1/analysis/{symbol}/support-resistance
 * </pre>
 */
@RestController
@RequestMapping("/api/v1/analysis")
public class AnalysisController {

    private final AnalysisService analysisService;

    public AnalysisController(AnalysisService analysisService) {
        this.analysisService = analysisService;
    }

    /**
     * Run analysis on stored candles and persist results.
     *
     * Example body:
     * <pre>
     * {
     *   "symbol": "EURUSD",
     *   "timeframe": "H1",
     *   "limit": 500
     * }
     * </pre>
     */
    @PostMapping("/compute")
    public ResponseEntity<ApiResponse<AnalysisResponse>> compute(
            @RequestBody AnalysisRequest request
    ) {
        try {
            AnalysisResponse result = analysisService.computeAndPersist(request);
            return ResponseEntity.ok(ApiResponse.success(
                    "Analysis complete: " + result.indicatorsPersisted() + " indicators, "
                    + result.classificationsPersisted() + " classifications persisted.",
                    result));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error(e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * Query persisted indicator values.
     * Example: GET /api/v1/analysis/EURUSD/indicators?timeframe=H1&indicator=EMA&period=20&limit=100
     */
    @GetMapping("/{symbol}/indicators")
    public ResponseEntity<ApiResponse<List<IndicatorResultResponse>>> getIndicators(
            @PathVariable String symbol,
            @RequestParam String timeframe,
            @RequestParam String indicator,
            @RequestParam int period,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to
    ) {
        try {
            List<IndicatorResultResponse> results =
                    analysisService.getIndicators(symbol, timeframe, indicator, period, from, to);
            return ResponseEntity.ok(ApiResponse.success(results.size() + " values.", results));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * Query persisted market classifications (trend direction, strength, volatility).
     * Example: GET /api/v1/analysis/EURUSD/classifications?timeframe=H1&limit=100
     */
    @GetMapping("/{symbol}/classifications")
    public ResponseEntity<ApiResponse<List<MarketClassificationResponse>>> getClassifications(
            @PathVariable String symbol,
            @RequestParam String timeframe,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "100") int limit
    ) {
        try {
            List<MarketClassificationResponse> results =
                    analysisService.getClassifications(symbol, timeframe, from, to, limit);
            return ResponseEntity.ok(ApiResponse.success(results.size() + " classifications.", results));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * Query persisted swing highs and lows.
     * Example: GET /api/v1/analysis/EURUSD/swings?timeframe=H1&from=2026-11-01T00:00:00Z
     */
    @GetMapping("/{symbol}/swings")
    public ResponseEntity<ApiResponse<List<SwingPointResponse>>> getSwings(
            @PathVariable String symbol,
            @RequestParam String timeframe,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to
    ) {
        try {
            List<SwingPointResponse> results =
                    analysisService.getSwings(symbol, timeframe, from, to);
            return ResponseEntity.ok(ApiResponse.success(results.size() + " swing points.", results));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * Query confirmed BOS and CHOCH events.
     * Example: GET /api/v1/analysis/EURUSD/structure-events?timeframe=H1
     */
    @GetMapping("/{symbol}/structure-events")
    public ResponseEntity<ApiResponse<List<StructureEventResponse>>> getStructureEvents(
            @PathVariable String symbol,
            @RequestParam String timeframe,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to
    ) {
        try {
            List<StructureEventResponse> results =
                    analysisService.getStructureEvents(symbol, timeframe, from, to);
            return ResponseEntity.ok(ApiResponse.success(
                    results.size() + " structure events.", results));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * Query persisted Fair Value Gaps and their mitigation status.
     * Example: GET /api/v1/analysis/EURUSD/fvg-zones?timeframe=H1
     */
    @GetMapping("/{symbol}/fvg-zones")
    public ResponseEntity<ApiResponse<List<FairValueGapResponse>>> getFairValueGaps(
            @PathVariable String symbol,
            @RequestParam String timeframe,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to
    ) {
        try {
            List<FairValueGapResponse> results =
                    analysisService.getFairValueGaps(symbol, timeframe, from, to);
            return ResponseEntity.ok(ApiResponse.success(
                    results.size() + " Fair Value Gaps.", results));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * Query persisted equal-high and equal-low liquidity pools.
     * Example: GET /api/v1/analysis/EURUSD/liquidity-zones?timeframe=H1
     */
    @GetMapping("/{symbol}/liquidity-zones")
    public ResponseEntity<ApiResponse<List<LiquidityZoneResponse>>> getLiquidityZones(
            @PathVariable String symbol,
            @RequestParam String timeframe,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to
    ) {
        try {
            List<LiquidityZoneResponse> results =
                    analysisService.getLiquidityZones(symbol, timeframe, from, to);
            return ResponseEntity.ok(ApiResponse.success(
                    results.size() + " liquidity zones.", results));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * Query active support and resistance levels.
     * Example: GET /api/v1/analysis/EURUSD/support-resistance?timeframe=H1
     */
    @GetMapping("/{symbol}/support-resistance")
    public ResponseEntity<ApiResponse<List<SupportResistanceLevelResponse>>> getSrLevels(
            @PathVariable String symbol,
            @RequestParam String timeframe
    ) {
        try {
            List<SupportResistanceLevelResponse> results =
                    analysisService.getSrLevels(symbol, timeframe);
            return ResponseEntity.ok(ApiResponse.success(
                    results.size() + " active S/R levels.", results));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error(e.getMessage()));
        }
    }
}
