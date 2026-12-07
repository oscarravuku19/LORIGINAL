package com.loriginal.lft.market.tick;

import com.loriginal.lft.common.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /api/v1/market/ticks/{symbol}}: latest tick with UTC time and quality status. Read-only. */
@RestController
@RequestMapping("/api/v1/market/ticks")
public class TickController {

    private final TickService service;

    public TickController(TickService service) {
        this.service = service;
    }

    /** Always HTTP 200 for a well-formed symbol; the verdict is in {@code data.status}. */
    @GetMapping("/{symbol}")
    public ResponseEntity<ApiResponse<TickResponse>> tick(@PathVariable String symbol) {
        if (symbol == null || !TickClient.SYMBOL.matcher(symbol).matches()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error("Invalid symbol."));
        }
        TickResponse t = service.tick(symbol);
        return ResponseEntity.ok(ApiResponse.success("Tick " + t.status() + ".", t));
    }
}
