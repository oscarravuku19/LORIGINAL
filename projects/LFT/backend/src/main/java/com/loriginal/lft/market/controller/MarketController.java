package com.loriginal.lft.market.controller;

import com.loriginal.lft.common.ApiResponse;
import com.loriginal.lft.market.dto.InstrumentResponse;
import com.loriginal.lft.market.dto.BrokerInstrumentResponse;
import com.loriginal.lft.market.dto.MarketStatusResponse;
import com.loriginal.lft.market.dto.SyncResult;
import com.loriginal.lft.market.dto.SyncRequest;
import com.loriginal.lft.market.dto.IngestResult;
import com.loriginal.lft.market.service.CandleService;
import com.loriginal.lft.market.service.InstrumentService;
import com.loriginal.lft.market.service.MarketStatusService;
import com.loriginal.lft.market.dto.CandleResponse;
import jakarta.validation.Valid;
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
 * Market data REST endpoints.
 *
 * <p>All endpoints require JWT authentication (enforced by {@code SecurityConfig}).
 * No execution or order-placement endpoints exist in this controller.</p>
 */
@RestController
@RequestMapping("/api/v1/market")
public class MarketController {

    private final InstrumentService instrumentService;
    private final CandleService candleService;
    private final MarketStatusService statusService;

    public MarketController(
            InstrumentService instrumentService,
            CandleService candleService,
            MarketStatusService statusService
    ) {
        this.instrumentService = instrumentService;
        this.candleService = candleService;
        this.statusService = statusService;
    }

    // ── Status ────────────────────────────────────────────────────────────────

    @GetMapping("/status")
    public ResponseEntity<ApiResponse<MarketStatusResponse>> status() {
        return ResponseEntity.ok(ApiResponse.success(
                "Market status retrieved.", statusService.getStatus()));
    }

    // ── Instruments ───────────────────────────────────────────────────────────

    @GetMapping("/instruments")
    public ResponseEntity<ApiResponse<List<InstrumentResponse>>> listInstruments() {
        List<InstrumentResponse> instruments = instrumentService.findAllActive()
                .stream().map(InstrumentResponse::from).toList();
        return ResponseEntity.ok(ApiResponse.success(
                instruments.size() + " active instruments.", instruments));
    }

    @GetMapping("/instruments/{symbol}")
    public ResponseEntity<ApiResponse<InstrumentResponse>> getInstrument(
            @PathVariable String symbol
    ) {
        return instrumentService.findBySymbol(symbol)
                .map(InstrumentResponse::from)
                .map(r -> ResponseEntity.ok(ApiResponse.success("Instrument found.", r)))
                .orElse(ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(ApiResponse.error("Instrument not found: " + symbol)));
    }

    @GetMapping("/instruments/{symbol}/mappings")
    public ResponseEntity<ApiResponse<List<BrokerInstrumentResponse>>> getBrokerMappings(
            @PathVariable String symbol
    ) {
        List<BrokerInstrumentResponse> mappings = instrumentService.findBrokerMappings(symbol)
                .stream().map(BrokerInstrumentResponse::from).toList();
        return ResponseEntity.ok(ApiResponse.success(
                mappings.size() + " broker mappings.", mappings));
    }

    @PostMapping("/instruments/sync")
    public ResponseEntity<ApiResponse<SyncResult>> syncInstruments(
            @Valid @RequestBody SyncRequest request
    ) {
        SyncResult result = instrumentService.syncFromBroker(request.brokerName());
        return ResponseEntity.ok(ApiResponse.success(result.message(), result));
    }

    // ── Candles ───────────────────────────────────────────────────────────────

    /**
     * Retrieve stored candles for a canonical symbol.
     *
     * <p>Query parameters:
     * <ul>
     *   <li>{@code timeframe} — required (M1, M5, M15, M30, H1, H4, D1, W1, MN1)</li>
     *   <li>{@code from} — ISO-8601 start time (optional)</li>
     *   <li>{@code to} — ISO-8601 end time (optional, defaults to now)</li>
     *   <li>{@code limit} — max candles (optional, default 500, max 5000)</li>
     * </ul>
     * Example: {@code GET /api/v1/market/candles/EURUSD?timeframe=H1&limit=200}
     */
    @GetMapping("/candles/{symbol}")
    public ResponseEntity<ApiResponse<List<CandleResponse>>> getCandles(
            @PathVariable String symbol,
            @RequestParam String timeframe,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "500") int limit
    ) {
        try {
            List<CandleResponse> candles = candleService.getCandles(
                    symbol, timeframe, from, to, limit);
            return ResponseEntity.ok(ApiResponse.success(
                    candles.size() + " candles.", candles));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error(e.getMessage()));
        }
    }

    /**
     * Trigger a candle ingestion from the Python service into the database.
     *
     * <p>Query parameters:
     * <ul>
     *   <li>{@code brokerName} — required</li>
     *   <li>{@code brokerSymbol} — required</li>
     *   <li>{@code timeframe} — required</li>
     *   <li>{@code from} — optional start time (resumes from last known if omitted)</li>
     *   <li>{@code limit} — optional batch size (default 500)</li>
     * </ul>
     */
    @PostMapping("/candles/ingest")
    public ResponseEntity<ApiResponse<IngestResult>> ingestCandles(
            @RequestParam String brokerName,
            @RequestParam String brokerSymbol,
            @RequestParam String timeframe,
            @RequestParam(required = false) Instant from,
            @RequestParam(defaultValue = "500") int limit
    ) {
        try {
            IngestResult result = candleService.ingestCandles(brokerName, brokerSymbol, timeframe, from, limit);
            return ResponseEntity.ok(ApiResponse.success(result.message(), result));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error(e.getMessage()));
        }
    }
}
