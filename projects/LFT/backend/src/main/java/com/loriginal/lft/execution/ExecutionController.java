package com.loriginal.lft.execution;

import com.loriginal.lft.common.ApiResponse;
import com.loriginal.lft.execution.ExecutionService.ExecutionOutcome;
import com.loriginal.lft.execution.ExecutionService.ExecutionRefusedException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

/** Demo execution API (JWT). Execute returns 403 while execution is disabled (the default). */
@RestController
@RequestMapping("/api/v1/execution")
public class ExecutionController {

    /** Binds {@link ExecutionProperties}. */
    @org.springframework.context.annotation.Configuration
    @EnableConfigurationProperties(ExecutionProperties.class)
    static class ExecutionConfig {
    }

    private final ExecutionService execution;

    public ExecutionController(ExecutionService execution) {
        this.execution = execution;
    }

    @GetMapping("/status")
    public ResponseEntity<ApiResponse<Map<String, Object>>> status() {
        Map<String, Object> s = execution.status();
        return ResponseEntity.ok(ApiResponse.success(Boolean.TRUE.equals(s.get("executionPossible"))
                ? "Demo execution possible." : "Demo execution DISABLED or blocked.", s));
    }

    /** Direct execution is intentionally disabled until the prepare/review/confirm workflow is available. */
    @PostMapping("/candidates/{id}/execute")
    public ResponseEntity<ApiResponse<ExecutionOutcome>> execute(@PathVariable UUID id, Authentication auth) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error(
                "Direct execution is disabled. A reviewed, short-lived execution preview and explicit confirmation are required."));
    }

    public record ConfirmRequest(String confirmationToken) {
    }

    @PostMapping("/candidates/{id}/prepare")
    public ResponseEntity<ApiResponse<ExecutionService.ExecutionPreview>> prepare(@PathVariable UUID id, Authentication auth) {
        try {
            ExecutionService.ExecutionPreview preview = execution.prepare(id, auth != null ? auth.getName() : "unknown");
            return ResponseEntity.ok(ApiResponse.success("Review the exact DEMO order details. The preview expires in 60 seconds.", preview));
        } catch (ExecutionRefusedException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error(e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.error(e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(ApiResponse.error(e.getMessage()));
        }
    }

    @PostMapping("/candidates/{id}/confirm")
    public ResponseEntity<ApiResponse<ExecutionOutcome>> confirm(@PathVariable UUID id, @RequestBody ConfirmRequest request,
                                                                  Authentication auth) {
        return run(() -> execution.confirm(id, request == null ? null : request.confirmationToken(),
                auth != null ? auth.getName() : "unknown"));
    }

    @PostMapping("/candidates/{id}/resolve")
    public ResponseEntity<ApiResponse<ExecutionOutcome>> resolve(@PathVariable UUID id, Authentication auth) {
        return run(() -> execution.resolve(id, auth != null ? auth.getName() : "unknown"));
    }

    private ResponseEntity<ApiResponse<ExecutionOutcome>> run(java.util.function.Supplier<ExecutionOutcome> call) {
        try {
            ExecutionOutcome o = call.get();
            return ResponseEntity.ok(ApiResponse.success("Candidate " + o.state() + " (" + o.result().status() + ").", o));
        } catch (ExecutionRefusedException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error(e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.error(e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(ApiResponse.error(e.getMessage()));
        }
    }
}
