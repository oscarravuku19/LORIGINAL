package com.loriginal.lft.broker;

import com.loriginal.lft.common.ApiResponse;
import com.loriginal.lft.market.time.BrokerTimeConverter;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Read-only broker state (JWT required). No endpoint here places, modifies or closes anything.
 *
 * <ul>
 *   <li>{@code GET /api/v1/broker/account}</li>
 *   <li>{@code GET /api/v1/broker/positions} (adds {@code timeUtc})</li>
 *   <li>{@code GET /api/v1/broker/deals?from&to} (UTC ISO instants; default today 00:00Z..now; adds {@code timeUtc})</li>
 *   <li>{@code GET /api/v1/broker/symbols/{symbol}/spec} (adds {@code tickTimeUtc})</li>
 * </ul>
 * Broker unavailable: 503. Unknown symbol: 404.
 */
@RestController
@RequestMapping("/api/v1/broker")
public class BrokerController {

    static final Duration MAX_DEALS_WINDOW = Duration.ofDays(62);
    private static final Pattern SYMBOL = Pattern.compile("[A-Za-z0-9._#&-]{1,32}");

    private final BrokerStateProvider broker;
    private final BrokerTimeConverter timeConverter;
    private final Clock clock;

    public BrokerController(BrokerStateProvider broker, BrokerTimeConverter timeConverter, Clock clock) {
        this.broker = broker;
        this.timeConverter = timeConverter;
        this.clock = clock;
    }

    /** A position plus its open time as true UTC (null when the raw time falls in a DST gap/overlap). */
    public record PositionView(BrokerPosition position, Instant timeUtc) {
    }

    /** A deal plus its time as true UTC (null when the raw time falls in a DST gap/overlap). */
    public record DealView(BrokerDeal deal, Instant timeUtc) {
    }

    /** A symbol spec plus the last tick time as true UTC. */
    public record SpecView(SymbolSpec spec, Instant tickTimeUtc) {
    }

    @GetMapping("/account")
    public ResponseEntity<ApiResponse<BrokerAccount>> account() {
        return ResponseEntity.ok(ApiResponse.success("Broker account.", broker.account()));
    }

    @GetMapping("/positions")
    public ResponseEntity<ApiResponse<List<PositionView>>> positions() {
        List<PositionView> out = broker.positions().stream()
                .map(p -> new PositionView(p, utc(p.timeRaw()))).toList();
        return ResponseEntity.ok(ApiResponse.success(out.size() + " open positions.", out));
    }

    @GetMapping("/deals")
    public ResponseEntity<ApiResponse<List<DealView>>> deals(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        Instant now = clock.instant();
        Instant f = from != null ? from : now.truncatedTo(ChronoUnit.DAYS);
        Instant t = to != null ? to : now;
        if (!f.isBefore(t)) {
            return ResponseEntity.badRequest().body(ApiResponse.error("'from' must be before 'to'."));
        }
        if (Duration.between(f, t).compareTo(MAX_DEALS_WINDOW) > 0) {
            return ResponseEntity.badRequest().body(ApiResponse.error("Window too large (max 62 days)."));
        }
        List<DealView> out = broker.deals(f, t).stream().map(d -> new DealView(d, utc(d.timeRaw()))).toList();
        return ResponseEntity.ok(ApiResponse.success(out.size() + " deals.", out));
    }

    @GetMapping("/symbols/{symbol}/spec")
    public ResponseEntity<ApiResponse<SpecView>> spec(@PathVariable String symbol) {
        if (!SYMBOL.matcher(symbol).matches()) {
            return ResponseEntity.badRequest().body(ApiResponse.error("Invalid symbol."));
        }
        SymbolSpec s = broker.symbolSpec(symbol);
        Instant tick = null;
        if (s.tickTimeMsc() != null) {
            try {
                tick = timeConverter.toUtcMillis(s.tickTimeMsc());
            } catch (RuntimeException e) {
                tick = null;
            }
        }
        return ResponseEntity.ok(ApiResponse.success("Symbol spec.", new SpecView(s, tick)));
    }

    private Instant utc(long raw) {
        try {
            return timeConverter.toUtc(raw);
        } catch (RuntimeException e) {
            return null;
        }
    }

    @ExceptionHandler(UnknownSymbolException.class)
    public ResponseEntity<ApiResponse<Void>> unknownSymbol(UnknownSymbolException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(e.getMessage()));
    }

    @ExceptionHandler(BrokerStateProvider.BrokerUnavailableException.class)
    public ResponseEntity<ApiResponse<Void>> unavailable(BrokerStateProvider.BrokerUnavailableException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ApiResponse.error("Broker state unavailable: " + e.getMessage()));
    }
}
