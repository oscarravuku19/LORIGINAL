package com.loriginal.lft.execution;

import com.loriginal.lft.broker.BrokerAccount;
import com.loriginal.lft.broker.BrokerStateProvider;
import com.loriginal.lft.execution.PythonExecutionClient.ExecutionResult;
import com.loriginal.lft.risk.api.KillSwitch;
import com.loriginal.lft.strategies.lifecycle.CandidateLifecycleService;
import com.loriginal.lft.strategies.lifecycle.CandidateLifecycleService.PreExecutionRisk;
import com.loriginal.lft.strategies.lifecycle.CandidateRepository;
import com.loriginal.lft.strategies.lifecycle.CandidateState;
import com.loriginal.lft.strategies.lifecycle.TradeCandidate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Restricted demo execution. An order is sent only when ALL hold, checked in this order:
 * <ol>
 *   <li>Java permission {@code lft.execution.demo-orders-enabled=true} and a token is configured;</li>
 *   <li>the central kill switch is released;</li>
 *   <li>the candidate is RISK_APPROVED (persisted decision from the risk gateway) and not expired;</li>
 *   <li>the connected account is DEMO and allow-listed ({@code login@server});</li>
 *   <li>a FRESH pre-execution risk evaluation (persisted) is APPROVED; its volume is used;</li>
 *   <li>no execution request exists yet for the candidate's deterministic client order id (idempotency).</li>
 * </ol>
 * The Python service then applies its own independent guards. Uncertain outcomes stay EXECUTION_PENDING and are
 * resolved only by lookup, never by resending. A fill without verified SL/TP engages the kill switch.
 */
@Service
public class ExecutionService {

    private static final Logger log = LoggerFactory.getLogger(ExecutionService.class);

    private final ExecutionProperties props;
    private final KillSwitch killSwitch;
    private final CandidateLifecycleService lifecycle;
    private final BrokerStateProvider broker;
    private final PythonExecutionClient client;
    private final Clock clock;

    public ExecutionService(ExecutionProperties props, KillSwitch killSwitch, CandidateLifecycleService lifecycle,
                            BrokerStateProvider broker, PythonExecutionClient client, Clock clock) {
        this.props = props;
        this.killSwitch = killSwitch;
        this.lifecycle = lifecycle;
        this.broker = broker;
        this.client = client;
        this.clock = clock;
    }

    /** Refusal before anything was sent. */
    public static class ExecutionRefusedException extends RuntimeException {
        public ExecutionRefusedException(String message) {
            super(message);
        }
    }

    public record ExecutionOutcome(UUID candidateId, String clientOrderId, CandidateState state, ExecutionResult result,
                                   List<String> notes) {
    }

    public ExecutionOutcome execute(UUID candidateId, String actor) {
        if (!props.demoOrdersEnabled()) {
            throw new ExecutionRefusedException("Execution is DISABLED (lft.execution.demo-orders-enabled=false).");
        }
        if (props.token().isBlank()) {
            throw new ExecutionRefusedException("Execution token is not configured.");
        }
        KillSwitch.State ks = killSwitch.state();
        if (ks.engaged()) {
            throw new ExecutionRefusedException("Kill switch is ENGAGED: " + ks.reason());
        }
        TradeCandidate c = lifecycle.require(candidateId);
        if (c.state() != CandidateState.RISK_APPROVED) {
            throw new ExecutionRefusedException("Candidate is " + c.state() + "; only RISK_APPROVED candidates can be executed.");
        }
        if (!clock.instant().isBefore(c.expiresAt())) {
            throw new ExecutionRefusedException("Candidate signal expired at " + c.expiresAt() + ".");
        }
        BrokerAccount acc = broker.account();
        String key = acc.login() + "@" + acc.server();
        if (!"DEMO".equals(acc.tradeMode())) {
            throw new ExecutionRefusedException("Account " + key + " trade_mode is " + acc.tradeMode() + "; only DEMO is allowed.");
        }
        if (!props.allowedAccounts().contains(key)) {
            throw new ExecutionRefusedException("Account " + key + " is not in lft.execution.allowed-accounts.");
        }
        PreExecutionRisk pre = lifecycle.preExecutionRisk(candidateId);
        if (!pre.decision().approved()) {
            throw new ExecutionRefusedException("Pre-execution risk check REJECTED: " + String.join("; ", pre.decision().reasons()));
        }

        String clientOrderId = c.clientOrderId();
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("client_order_id", clientOrderId);
        request.put("symbol", c.symbol());
        request.put("side", c.direction().name());
        request.put("volume", pre.decision().volume().toPlainString());
        request.put("sl", c.stopLoss().stripTrailingZeros().toPlainString());
        request.put("tp", c.takeProfit().stripTrailingZeros().toPlainString());
        request.put("deviation_points", props.deviationPoints());
        request.put("magic", props.magic());
        request.put("expected_price", null);

        CandidateRepository repo = lifecycle.repository();
        UUID requestId = UUID.randomUUID();
        Instant now = clock.instant();
        if (!repo.insertExecutionRequest(requestId, c.id(), pre.riskDecisionId(), clientOrderId, c.symbol(), c.direction(),
                pre.decision().volume(), c.stopLoss(), c.takeProfit(), request, actor, now)) {
            throw new ExecutionRefusedException("An execution request already exists for " + clientOrderId + " (idempotency).");
        }
        lifecycle.transition(c, CandidateState.EXECUTION_PENDING, "Execution requested by " + actor + " as " + clientOrderId
                + " volume " + pre.decision().volume(), actor, Map.of("executionRequestId", requestId.toString()));

        ExecutionResult r = client.send(request, props.token());
        repo.insertExecutionResponse(requestId, "SEND", r.status(), r.retcode(), r, clock.instant());
        return apply(lifecycle.require(candidateId), r, "send");
    }

    /** Resolve an EXECUTION_PENDING candidate by lookup only. Never sends an order. */
    public ExecutionOutcome resolve(UUID candidateId, String actor) {
        TradeCandidate c = lifecycle.require(candidateId);
        if (c.state() != CandidateState.EXECUTION_PENDING) {
            throw new ExecutionRefusedException("Candidate is " + c.state() + ", not EXECUTION_PENDING.");
        }
        CandidateRepository repo = lifecycle.repository();
        UUID requestId = repo.executionRequestId(c.clientOrderId())
                .orElseThrow(() -> new IllegalStateException("No execution request recorded for " + c.clientOrderId()));
        ExecutionResult r;
        try {
            r = client.lookup(c.clientOrderId(), props.token());
        } catch (RuntimeException e) {
            r = ExecutionResult.local(c.clientOrderId(), "UNCERTAIN", "Lookup failed: " + e.getMessage());
        }
        repo.insertExecutionResponse(requestId, "LOOKUP", r.status(), r.retcode(), r, clock.instant());
        if ("NOT_FOUND".equals(r.status())) {
            Instant requestedAt = c.updatedAt();
            if (clock.instant().isBefore(requestedAt.plusSeconds(props.uncertainResolveAfterSeconds()))) {
                return new ExecutionOutcome(c.id(), c.clientOrderId(), c.state(), r,
                        List.of("Not found yet; retry the lookup after " + props.uncertainResolveAfterSeconds() + " s. No order was resent."));
            }
        }
        return apply(c, r, "lookup by " + actor);
    }

    private ExecutionOutcome apply(TradeCandidate c, ExecutionResult r, String via) {
        List<String> notes = new ArrayList<>();
        String status = r.status() == null ? "UNCERTAIN" : r.status();
        boolean filled = "FILLED".equals(status) || "PARTIAL".equals(status)
                || ("DUPLICATE".equals(status) && r.positionTicket() != null);
        if (filled) {
            boolean protectedOk = Boolean.TRUE.equals(r.protectionVerified());
            String reason = status + " via " + via + ": position " + r.positionTicket() + " volume " + r.volumeFilled() + " at " + r.price()
                    + (protectedOk ? ", SL/TP verified on the position" : ", SL/TP NOT VERIFIED");
            lifecycle.transition(c, CandidateState.EXECUTED, reason, "execution", Map.of("status", status));
            if (!protectedOk) {
                killSwitch.engage("Position " + r.positionTicket() + " for " + c.clientOrderId()
                        + " has no verified SL/TP; manual intervention required.", "execution");
                notes.add("Kill switch ENGAGED: protection not verified on the resulting position.");
            }
        } else if ("REJECTED".equals(status) || "BLOCKED".equals(status) || "NOT_FOUND".equals(status)) {
            lifecycle.transition(c, CandidateState.FAILED, status + " via " + via + ": " + String.join("; ",
                    r.details() == null ? List.of() : r.details()) + (r.retcodeName() != null ? " (" + r.retcodeName() + ")" : ""),
                    "execution", Map.of("status", status));
        } else {
            notes.add("Outcome " + status + ": candidate stays EXECUTION_PENDING. Resolve with POST .../resolve (lookup only).");
            log.warn("Execution {} for {} is {}; awaiting lookup", c.clientOrderId(), c.id(), status);
        }
        return new ExecutionOutcome(c.id(), c.clientOrderId(), lifecycle.require(c.id()).state(), r, notes);
    }

    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("demoOrdersEnabled", props.demoOrdersEnabled());
        m.put("tokenConfigured", !props.token().isBlank());
        m.put("allowedAccounts", props.allowedAccounts());
        KillSwitch.State ks = killSwitch.state();
        m.put("killSwitchEngaged", ks.engaged());
        m.put("killSwitchReason", ks.reason());
        try {
            BrokerAccount a = broker.account();
            m.put("account", a.login() + "@" + a.server());
            m.put("accountTradeMode", a.tradeMode());
            m.put("accountAllowed", "DEMO".equals(a.tradeMode()) && props.allowedAccounts().contains(a.login() + "@" + a.server()));
        } catch (RuntimeException e) {
            m.put("account", null);
            m.put("accountError", e.getMessage());
        }
        try {
            m.put("python", client.status());
        } catch (RuntimeException e) {
            m.put("python", Map.of("error", String.valueOf(e.getMessage())));
        }
        boolean javaReady = props.demoOrdersEnabled() && !props.token().isBlank() && !ks.engaged()
                && Boolean.TRUE.equals(m.get("accountAllowed"));
        m.put("executionPossible", javaReady);
        return m;
    }
}
