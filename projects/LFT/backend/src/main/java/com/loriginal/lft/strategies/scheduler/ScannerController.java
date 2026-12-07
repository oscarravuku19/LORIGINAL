package com.loriginal.lft.strategies.scheduler;

import com.loriginal.lft.common.ApiResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Scanner status, run history and manual run (JWT). A run creates and risk-evaluates candidates; it never executes. */
@RestController
@RequestMapping("/api/v1/scanner")
public class ScannerController {

    private final AutoScanService scans;

    public ScannerController(AutoScanService scans) {
        this.scans = scans;
    }

    @GetMapping("/status")
    public ResponseEntity<ApiResponse<AutoScanService.Status>> status() {
        return ResponseEntity.ok(ApiResponse.success("Scanner status.", scans.status()));
    }

    @GetMapping("/runs")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> runs(@RequestParam(defaultValue = "50") int limit) {
        try {
            List<Map<String, Object>> r = scans.recentRuns(limit);
            return ResponseEntity.ok(ApiResponse.success(r.size() + " scan runs.", r));
        } catch (DataAccessException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(ApiResponse.error(
                    "Scan history unavailable (V10 tables are applied only in the test environment)."));
        }
    }

    @PostMapping("/run")
    public ResponseEntity<ApiResponse<AutoScanService.RunSummary>> run() {
        AutoScanService.RunSummary s = scans.run("MANUAL");
        HttpStatus code = "FAILED".equals(s.status()) ? HttpStatus.INTERNAL_SERVER_ERROR
                : "SKIPPED".equals(s.status()) ? HttpStatus.CONFLICT : HttpStatus.OK;
        return ResponseEntity.status(code).body(code == HttpStatus.OK
                ? ApiResponse.success("Scan " + s.status() + ": " + s.candidatesCreated() + " new candidates.", s)
                : new ApiResponse<>(false, "Scan " + s.status() + ": " + s.message(), s, java.time.Instant.now()));
    }
}
