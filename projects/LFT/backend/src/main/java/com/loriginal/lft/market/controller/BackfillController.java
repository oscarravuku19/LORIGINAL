package com.loriginal.lft.market.controller;

import com.loriginal.lft.common.ApiResponse;
import com.loriginal.lft.market.dto.BackfillJobResponse;
import com.loriginal.lft.market.dto.BackfillRequest;
import com.loriginal.lft.market.service.BackfillService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * REST endpoints for historical candle backfill jobs.
 *
 * <p>All endpoints require JWT authentication.
 * No trade execution. READ-ONLY market data operations only.</p>
 *
 * <h2>Typical workflow</h2>
 * <ol>
 *   <li>POST /backfill — start a job (blocks until complete)</li>
 *   <li>GET  /backfill — list all jobs with progress</li>
 *   <li>GET  /backfill/{id} — single job status</li>
 *   <li>POST /backfill/{id}/resume — resume a failed job</li>
 *   <li>POST /backfill/{id}/cancel — cancel a pending/running job</li>
 * </ol>
 */
@RestController
@RequestMapping("/api/v1/market/backfill")
public class BackfillController {

    private final BackfillService backfillService;

    public BackfillController(BackfillService backfillService) {
        this.backfillService = backfillService;
    }

    /**
     * Start a new backfill job and wait for it to complete.
     *
     * <p>Example body:
     * <pre>
     * {
     *   "brokerName": "MyBroker",
     *   "brokerSymbol": "EURUSD",
     *   "timeframe": "H1",
     *   "from": "2024-01-01T00:00:00Z",
     *   "to": "2026-12-01T00:00:00Z",
     *   "batchSize": 1000
     * }
     * </pre>
     */
    @PostMapping
    public ResponseEntity<ApiResponse<BackfillJobResponse>> startBackfill(
            @Valid @RequestBody BackfillRequest request
    ) {
        try {
            BackfillJobResponse result = backfillService.createAndRun(request);
            return ResponseEntity.ok(ApiResponse.success(
                    "Backfill " + result.status() + ": " + result.totalPersisted() + " candles persisted.",
                    result));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error(e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(ApiResponse.error(e.getMessage()));
        }
    }

    /** List all backfill jobs, newest first. */
    @GetMapping
    public ResponseEntity<ApiResponse<List<BackfillJobResponse>>> listJobs() {
        List<BackfillJobResponse> jobs = backfillService.listAll();
        return ResponseEntity.ok(ApiResponse.success(jobs.size() + " backfill jobs.", jobs));
    }

    /** Get a single job by ID. */
    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<BackfillJobResponse>> getJob(
            @PathVariable UUID id
    ) {
        try {
            return ResponseEntity.ok(ApiResponse.success("Job found.", backfillService.getById(id)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(ApiResponse.error(e.getMessage()));
        }
    }

    /** Resume a FAILED or PENDING job from its last cursor position. */
    @PostMapping("/{id}/resume")
    public ResponseEntity<ApiResponse<BackfillJobResponse>> resumeJob(
            @PathVariable UUID id
    ) {
        try {
            BackfillJobResponse result = backfillService.resume(id);
            return ResponseEntity.ok(ApiResponse.success(
                    "Resumed. Status: " + result.status(), result));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(ApiResponse.error(e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(ApiResponse.error(e.getMessage()));
        }
    }

    /** Cancel a PENDING or RUNNING job. */
    @PostMapping("/{id}/cancel")
    public ResponseEntity<ApiResponse<BackfillJobResponse>> cancelJob(
            @PathVariable UUID id
    ) {
        try {
            BackfillJobResponse result = backfillService.cancel(id);
            return ResponseEntity.ok(ApiResponse.success("Job cancelled.", result));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(ApiResponse.error(e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(ApiResponse.error(e.getMessage()));
        }
    }
}
