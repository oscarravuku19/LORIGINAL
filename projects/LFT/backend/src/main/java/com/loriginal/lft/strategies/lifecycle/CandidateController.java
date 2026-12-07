package com.loriginal.lft.strategies.lifecycle;

import com.loriginal.lft.common.ApiResponse;
import com.loriginal.lft.risk.api.KillSwitch;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Candidate lifecycle, risk decision history and kill switch API (JWT). Reads and audited state changes only;
 * nothing here places orders. Requires the V10 tables (test environment); without them endpoints return 503.
 */
@RestController
public class CandidateController {

    private final CandidateLifecycleService lifecycle;
    private final KillSwitch killSwitch;

    public CandidateController(CandidateLifecycleService lifecycle, KillSwitch killSwitch) {
        this.lifecycle = lifecycle;
        this.killSwitch = killSwitch;
    }

    /** {@code riskDecision} is the most recent of {@code riskDecisions} (null if none). */
    public record CandidateDetail(TradeCandidate candidate, List<Map<String, Object>> events, Map<String, Object> riskDecision,
                                  List<Map<String, Object>> riskDecisions, List<Map<String, Object>> executions) {
    }

    public record ReasonRequest(String reason) {
    }

    public record KillSwitchRequest(Boolean engaged, String reason) {
    }

    @GetMapping("/api/v1/candidates")
    public ResponseEntity<ApiResponse<Map<String, Object>>> list(@RequestParam(required = false) String status,
                                                                @RequestParam(defaultValue = "100") int limit) {
        return guarded(() -> {
            CandidateState s = status == null || status.isBlank() ? null : CandidateState.valueOf(status.trim().toUpperCase());
            List<TradeCandidate> items = lifecycle.list(s, limit);
            return ApiResponse.success(items.size() + " candidates.", Map.of("items", items,
                    "countsByState", lifecycle.repository().countsByState()));
        });
    }

    @GetMapping("/api/v1/candidates/{id}")
    public ResponseEntity<ApiResponse<CandidateDetail>> get(@PathVariable UUID id) {
        return guarded(() -> {
            TradeCandidate c = lifecycle.require(id);
            CandidateRepository r = lifecycle.repository();
            List<Map<String, Object>> decisions = r.riskDecisions(id, null, 50);
            return ApiResponse.success("Candidate " + c.state() + ".", new CandidateDetail(c, r.events(id),
                    decisions.isEmpty() ? null : decisions.getFirst(), decisions, r.executions(id)));
        });
    }

    @PostMapping("/api/v1/candidates/{id}/cancel")
    public ResponseEntity<ApiResponse<TradeCandidate>> cancel(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest body,
                                                              Authentication auth) {
        return guarded(() -> ApiResponse.success("Candidate cancelled.",
                lifecycle.cancel(id, body != null ? body.reason() : null, actor(auth))));
    }

    @GetMapping("/api/v1/risk/decisions")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> decisions(@RequestParam(required = false) String outcome,
                                                                           @RequestParam(defaultValue = "100") int limit) {
        return guarded(() -> {
            String o = outcome == null || outcome.isBlank() ? null : outcome.trim().toUpperCase();
            if (o != null && !o.equals("APPROVED") && !o.equals("REJECTED")) throw new IllegalArgumentException("outcome must be APPROVED or REJECTED");
            List<Map<String, Object>> rows = lifecycle.repository().riskDecisions(null, o, Math.max(1, Math.min(limit, 500)));
            return ApiResponse.success(rows.size() + " risk decisions.", rows);
        });
    }

    @GetMapping("/api/v1/risk/kill-switch")
    public ResponseEntity<ApiResponse<KillSwitch.State>> killSwitchState() {
        KillSwitch.State s = killSwitch.state();
        return ResponseEntity.ok(ApiResponse.success(s.engaged() ? "Kill switch ENGAGED." : "Kill switch released.", s));
    }

    @PostMapping("/api/v1/risk/kill-switch")
    public ResponseEntity<ApiResponse<KillSwitch.State>> setKillSwitch(@RequestBody KillSwitchRequest body, Authentication auth) {
        return guarded(() -> {
            if (body == null || body.engaged() == null) throw new IllegalArgumentException("'engaged' (true/false) is required.");
            if (body.reason() == null || body.reason().isBlank()) throw new IllegalArgumentException("'reason' is required.");
            KillSwitch.State s = body.engaged() ? killSwitch.engage(body.reason(), actor(auth)) : killSwitch.release(body.reason(), actor(auth));
            return ApiResponse.success(s.engaged() ? "Kill switch ENGAGED." : "Kill switch released.", s);
        });
    }

    static String actor(Authentication auth) {
        return auth != null && auth.getName() != null ? auth.getName() : "unknown";
    }

    private <T> ResponseEntity<ApiResponse<T>> guarded(java.util.function.Supplier<ApiResponse<T>> body) {
        try {
            return ResponseEntity.ok(body.get());
        } catch (IllegalArgumentException e) {
            HttpStatus st = e.getMessage() != null && e.getMessage().startsWith("Candidate not found") ? HttpStatus.NOT_FOUND : HttpStatus.BAD_REQUEST;
            return ResponseEntity.status(st).body(ApiResponse.error(e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.error(e.getMessage()));
        } catch (com.loriginal.lft.risk.killswitch.PersistentKillSwitch.KillSwitchWriteException e) {
            // a failed or unconfirmed kill-switch write is never reported as success
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(ApiResponse.error(e.getMessage()));
        } catch (DataAccessException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(ApiResponse.error("Lifecycle storage unavailable (V10 tables are applied only in the test environment): "
                            + e.getMostSpecificCause().getMessage()));
        }
    }
}
