package com.loriginal.lft.backtest;

import com.loriginal.lft.common.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Backtest API (JWT required like every non-auth endpoint). Historical simulation only: reads MT5 history through the
 * Python service, writes nothing to a database and places no orders. Results are labelled {@code resultType=BACKTEST}.
 *
 * <ul>
 *   <li>{@code POST /api/v1/backtests} runs synchronously (can take minutes for long windows) and returns the report</li>
 *   <li>{@code GET  /api/v1/backtests} summaries, newest first</li>
 *   <li>{@code GET  /api/v1/backtests/{id}} full report</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/backtests")
public class BacktestController {

    private final BacktestService service;

    public BacktestController(BacktestService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<BacktestReport>> run(@RequestBody BacktestRequest request) {
        try {
            BacktestReport r = service.run(request);
            return ResponseEntity.ok(ApiResponse.success("BACKTEST (historical simulation, not live or demo performance): "
                    + r.summary().trades() + " trades.", r));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error(e.getMessage()));
        } catch (BacktestDataException e) {
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(ApiResponse.error("Backtest aborted: " + e.getMessage()));
        } catch (BacktestUnavailableException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(ApiResponse.error(e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.error(e.getMessage()));
        }
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<BacktestService.Summary>>> list() {
        List<BacktestService.Summary> out = service.list();
        return ResponseEntity.ok(ApiResponse.success(out.size() + " backtest runs (in memory).", out));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<BacktestReport>> get(@PathVariable String id) {
        return service.get(id)
                .map(r -> ResponseEntity.ok(ApiResponse.success("Backtest " + id, r)))
                .orElse(ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error("No backtest " + id + ".")));
    }
}
