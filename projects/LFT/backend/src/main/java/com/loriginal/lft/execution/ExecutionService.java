package com.loriginal.lft.execution;

import com.loriginal.lft.broker.BrokerAccount;
import com.loriginal.lft.broker.BrokerStateProvider;
import com.loriginal.lft.execution.PythonExecutionClient.ExecutionResult;
import com.loriginal.lft.broker.SymbolSpec;
import com.loriginal.lft.risk.RiskParameters;
import com.loriginal.lft.risk.api.KillSwitch;
import com.loriginal.lft.risk.api.RiskDecision;
import com.loriginal.lft.risk.api.TradeIntent;
import com.loriginal.lft.strategies.lifecycle.CandidateLifecycleService;
import com.loriginal.lft.strategies.lifecycle.CandidateLifecycleService.PreExecutionRisk;
import com.loriginal.lft.strategies.lifecycle.CandidateRepository;
import com.loriginal.lft.strategies.lifecycle.CandidateState;
import com.loriginal.lft.strategies.lifecycle.TradeCandidate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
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
 *   <li>a FRESH pre-execution risk evaluation (persisted) is APPROVED; its volume, SL and TP (prepared from the live
 *       quote) are the only values sent;</li>
 *   <li>an {@link ExecutionAuthorization} is issued: the approval matches the candidate (symbol, side, structural SL)
 *       and is at most {@link #MAX_APPROVAL_AGE} old; the quote is re-read and has not moved beyond the deviation limit
 *       nor below the minimum R:R; the account is re-read (same login/server, DEMO, trading allowed);</li>
 *   <li>the kill switch is re-read (engaged or unreadable = refuse) before the request is recorded;</li>
 *   <li>no execution request exists yet for the candidate's deterministic client order id (idempotency);</li>
 *   <li>immediately before the send the kill switch is read once more and the authorization must not have expired
 *       ({@link #AUTHORIZATION_TTL}); otherwise the candidate is FAILED with nothing sent.</li>
 * </ol>
 * The final authorization is audited in the EXECUTION_PENDING transition event. This is not atomic with the broker:
 * the remaining window between the last read and the fill is covered by the Python guards and the order deviation.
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
    private final RiskParameters riskParameters;

    public ExecutionService(ExecutionProperties props, KillSwitch killSwitch, CandidateLifecycleService lifecycle,
                            BrokerStateProvider broker, PythonExecutionClient client, Clock clock, RiskParameters riskParameters) {
        this.props = props;
        this.killSwitch = killSwitch;
        this.lifecycle = lifecycle;
        this.broker = broker;
        this.client = client;
        this.clock = clock;
        this.riskParameters = riskParameters;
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

    private static final Duration PREVIEW_TTL = Duration.ofSeconds(60);
    private static final int MAX_PENDING_PREVIEWS = 1000;
    private final java.util.concurrent.ConcurrentMap<String, PreviewTicket> pendingPreviews = new java.util.concurrent.ConcurrentHashMap<>();

    /** Exact, short-lived order preview. The token is single-use and bound to the authenticated actor. */
    public record ExecutionPreview(String confirmationToken, Instant expiresAt, String account, String accountMode,
                                   String accountCurrency, String symbol, String side, BigDecimal volume,
                                   BigDecimal approvedEntry, BigDecimal liveEntry, BigDecimal stopLoss,
                                   BigDecimal takeProfit, BigDecimal riskAmount, BigDecimal riskPercent,
                                   BigDecimal rewardRisk, UUID riskDecisionId) {
    }

    private record PreviewTicket(UUID candidateId, String actor, Instant expiresAt, String account,
                                 UUID riskDecisionId, String symbol, TradeIntent.Side side, BigDecimal volume,
                                 BigDecimal entry, BigDecimal liveEntry, BigDecimal stopLoss, BigDecimal takeProfit,
                                 BigDecimal riskAmount, BigDecimal riskPercent, BigDecimal rewardRisk, String currency) {
    }

    private record PreparedOrder(TradeCandidate candidate, BrokerAccount account, String accountKey,
                                 PreExecutionRisk pre, ExecutionAuthorization authorization) {
    }

    /** Creates a preview only; it does not record an execution request, transition the candidate or contact Python. */
    public ExecutionPreview prepare(UUID candidateId, String actor) {
        PreparedOrder prepared = preflight(candidateId);
        RiskDecision d = prepared.pre().decision();
        if (d.riskAmount() == null || d.riskAmount().signum() <= 0 || d.riskPercent() == null
                || d.riskPercent().signum() <= 0 || d.rewardRisk() == null || d.rewardRisk().signum() <= 0
                || d.accountCurrency() == null || d.accountCurrency().isBlank()) {
            throw new ExecutionRefusedException("Risk approval is missing a positive cash risk, risk percentage, reward:risk or account currency. No preview was created.");
        }
        Instant now = clock.instant();
        pendingPreviews.entrySet().removeIf(e -> !now.isBefore(e.getValue().expiresAt()));
        if (pendingPreviews.size() >= MAX_PENDING_PREVIEWS) {
            throw new ExecutionRefusedException("Too many pending execution previews. Try again shortly.");
        }
        String token = UUID.randomUUID().toString();
        ExecutionAuthorization a = prepared.authorization();
        PreviewTicket ticket = new PreviewTicket(candidateId, actor, now.plus(PREVIEW_TTL), prepared.accountKey(),
                prepared.pre().riskDecisionId(), a.symbol(), a.side(), a.volume(), a.entry(), a.liveEntry(),
                a.stopLoss(), a.takeProfit(), d.riskAmount(), d.riskPercent(), d.rewardRisk(), d.accountCurrency());
        pendingPreviews.put(token, ticket);
        return new ExecutionPreview(token, ticket.expiresAt(), ticket.account(), prepared.account().tradeMode(),
                ticket.currency(), ticket.symbol(), ticket.side().name(), ticket.volume(), ticket.entry(), ticket.liveEntry(),
                ticket.stopLoss(), ticket.takeProfit(), ticket.riskAmount(), ticket.riskPercent(), ticket.rewardRisk(),
                ticket.riskDecisionId());
    }

    /** Consumes the preview once, revalidates every reviewed value, then sends only that validated order. */
    public ExecutionOutcome confirm(UUID candidateId, String token, String actor) {
        if (token == null || token.isBlank()) throw new ExecutionRefusedException("A confirmation token is required.");
        PreviewTicket ticket = pendingPreviews.remove(token);
        if (ticket == null) throw new ExecutionRefusedException("Preview is missing, expired or already used. Prepare a new preview.");
        if (!ticket.candidateId().equals(candidateId) || !ticket.actor().equals(actor)) {
            throw new ExecutionRefusedException("Preview does not belong to this candidate and authenticated user.");
        }
        if (!clock.instant().isBefore(ticket.expiresAt())) {
            throw new ExecutionRefusedException("Preview expired. Prepare a new preview.");
        }
        PreparedOrder current = preflight(candidateId);
        RiskDecision d = current.pre().decision();
        ExecutionAuthorization a = current.authorization();
        // A fresh PRE_EXECUTION decision receives a new database ID; compare the reviewed decision values,
        // not its generated row ID. The new decision ID is retained for the execution audit.
        boolean same = ticket.account().equals(current.accountKey())
                && ticket.symbol().equals(a.symbol()) && ticket.side() == a.side()
                && same(ticket.volume(), a.volume()) && same(ticket.entry(), a.entry())
                && same(ticket.liveEntry(), a.liveEntry()) && same(ticket.stopLoss(), a.stopLoss())
                && same(ticket.takeProfit(), a.takeProfit()) && same(ticket.riskAmount(), d.riskAmount())
                && same(ticket.riskPercent(), d.riskPercent()) && same(ticket.rewardRisk(), d.rewardRisk())
                && java.util.Objects.equals(ticket.currency(), d.accountCurrency());
        if (!same) {
            throw new ExecutionRefusedException("Market quote, account or risk approval changed after review. The preview was consumed; prepare and review a new one.");
        }
        return sendAuthorized(current, actor);
    }

    private static boolean same(BigDecimal left, BigDecimal right) {
        return left != null && right != null && left.compareTo(right) == 0;
    }

    /** Existing service-level entry retained for internal tests; the HTTP direct-execution route remains blocked. */
    public ExecutionOutcome execute(UUID candidateId, String actor) {
        return sendAuthorized(preflight(candidateId), actor);
    }

    private PreparedOrder preflight(UUID candidateId) {
        if (!props.demoOrdersEnabled()) {
            throw new ExecutionRefusedException("Execution is DISABLED (lft.execution.demo-orders-enabled=false).");
        }
        if (props.token().isBlank()) throw new ExecutionRefusedException("Execution token is not configured.");
        requireKillSwitchReleased("before execution review");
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
        if (!acc.tradeAllowed()) throw new ExecutionRefusedException("MT5 account trade_allowed is false.");
        if (!acc.tradeExpert()) throw new ExecutionRefusedException("MT5 account trade_expert is false.");
        PreExecutionRisk pre = lifecycle.preExecutionRisk(candidateId);
        if (!pre.decision().approved()) {
            throw new ExecutionRefusedException("Pre-execution risk check REJECTED: " + String.join("; ", pre.decision().reasons()));
        }
        return new PreparedOrder(c, acc, key, pre, authorize(c, pre.decision(), pre.riskDecisionId(), key));
    }

    private ExecutionOutcome sendAuthorized(PreparedOrder prepared, String actor) {
        TradeCandidate c = prepared.candidate();
        PreExecutionRisk pre = prepared.pre();
        ExecutionAuthorization auth = prepared.authorization();
        String clientOrderId = c.clientOrderId();
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("client_order_id", clientOrderId);
        request.put("symbol", auth.symbol());
        request.put("side", auth.side().name());
        request.put("volume", auth.volume().toPlainString());
        request.put("sl", auth.stopLoss().stripTrailingZeros().toPlainString());
        request.put("tp", auth.takeProfit().stripTrailingZeros().toPlainString());
        request.put("deviation_points", props.deviationPoints());
        request.put("magic", props.magic());
        request.put("expected_price", auth.entry().stripTrailingZeros().toPlainString());
        requireMatches(auth, request);
        requireKillSwitchReleased("before recording the execution request");
        CandidateRepository repo = lifecycle.repository();
        UUID requestId = UUID.randomUUID();
        Instant now = clock.instant();
        if (!repo.insertExecutionRequest(requestId, c.id(), pre.riskDecisionId(), clientOrderId, auth.symbol(), auth.side(),
                auth.volume(), auth.stopLoss(), auth.takeProfit(), request, actor, now)) {
            throw new ExecutionRefusedException("An execution request already exists for " + clientOrderId + " (idempotency).");
        }
        Map<String, Object> payload = new LinkedHashMap<>(auth.audit());
        payload.put("executionRequestId", requestId.toString());
        lifecycle.transition(c, CandidateState.EXECUTION_PENDING, "Execution authorized for " + actor + " as " + clientOrderId
                + " volume " + auth.volume() + " SL " + auth.stopLoss() + " TP " + auth.takeProfit() + " expected " + auth.entry()
                + " (authorization valid until " + auth.expiresAt() + ")", actor, payload);
        String lastGate = finalGate(auth);
        if (lastGate != null) {
            ExecutionResult blocked = ExecutionResult.local(clientOrderId, "BLOCKED", lastGate + " Nothing was sent.");
            log.warn("Execution {} blocked at the final gate: {}", clientOrderId, lastGate);
            return apply(lifecycle.require(c.id()), blocked, "final gate");
        }
        ExecutionResult r = client.send(request, props.token());
        repo.insertExecutionResponse(requestId, "SEND", r.status(), r.retcode(), r, clock.instant());
        return apply(lifecycle.require(c.id()), r, "send");
    }

    // ── authorization (requirement G) ─────────────────────────────────────────

    /** Maximum age of the PRE_EXECUTION risk decision when the authorization is issued. */
    static final Duration MAX_APPROVAL_AGE = Duration.ofSeconds(10);
    /** Lifetime of an execution authorization; the send must happen before it expires. */
    static final Duration AUTHORIZATION_TTL = Duration.ofSeconds(5);

    /**
     * Short-lived, in-memory authorization binding exactly the values that may be sent. It is issued only after the
     * approval was matched against the candidate, the quote and account were re-read, and the kill switch was released.
     * It is not a lock: the broker state can still change between the last read and the broker fill (no atomicity is
     * claimed); the Python service's own guards and the order deviation limit are the remaining protections.
     */
    record ExecutionAuthorization(UUID candidateId, UUID riskDecisionId, String account, String symbol, TradeIntent.Side side,
                                  BigDecimal volume, BigDecimal stopLoss, BigDecimal takeProfit, BigDecimal entry,
                                  BigDecimal liveEntry, Instant approvalEvaluatedAt, Instant issuedAt, Instant expiresAt) {
        Map<String, Object> audit() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("authorization", "ISSUED");
            m.put("riskDecisionId", String.valueOf(riskDecisionId));
            m.put("account", account);
            m.put("symbol", symbol);
            m.put("side", side.name());
            m.put("volume", volume.toPlainString());
            m.put("stopLoss", stopLoss.toPlainString());
            m.put("takeProfit", takeProfit.toPlainString());
            m.put("approvedEntry", entry.toPlainString());
            m.put("liveEntryAtAuthorization", liveEntry.toPlainString());
            m.put("approvalEvaluatedAt", String.valueOf(approvalEvaluatedAt));
            m.put("issuedAt", issuedAt.toString());
            m.put("expiresAt", expiresAt.toString());
            return m;
        }
    }

    private ExecutionAuthorization authorize(TradeCandidate c, RiskDecision d, UUID riskDecisionId, String accountKey) {
        Instant now = clock.instant();
        List<String> problems = new ArrayList<>();
        if (!c.symbol().equals(d.symbol())) problems.add("approval symbol " + d.symbol() + " != candidate " + c.symbol());
        if (c.direction() != d.side()) problems.add("approval side " + d.side() + " != candidate " + c.direction());
        if (d.volume() == null || d.volume().signum() <= 0) problems.add("approval has no positive volume");
        if (d.stopLoss() == null || d.takeProfit() == null || d.entryPrice() == null) {
            problems.add("approval lacks the validated entry/SL/TP (entry=" + d.entryPrice() + " SL=" + d.stopLoss() + " TP=" + d.takeProfit() + ")");
        }
        if (d.evaluatedAt() == null || d.evaluatedAt().isBefore(now.minus(MAX_APPROVAL_AGE)) || d.evaluatedAt().isAfter(now.plusSeconds(1))) {
            problems.add("approval evaluated at " + d.evaluatedAt() + " is not within " + MAX_APPROVAL_AGE.toSeconds() + " s of " + now);
        }
        if (!problems.isEmpty()) {
            throw new ExecutionRefusedException("Approval does not authorize this order: " + String.join("; ", problems));
        }
        boolean buy = d.side() == TradeIntent.Side.BUY;
        // the approved stop must not be looser than the candidate's structural stop by more than tick alignment
        SymbolSpec spec;
        try {
            spec = broker.symbolSpec(c.symbol());
        } catch (RuntimeException e) {
            throw new ExecutionRefusedException("Quote unavailable at authorization: " + e.getMessage());
        }
        if (spec == null || spec.bid() == null || spec.ask() == null || spec.bid().signum() <= 0 || spec.ask().compareTo(spec.bid()) < 0
                || spec.tradeTickSize() == null || spec.tradeTickSize().signum() <= 0) {
            throw new ExecutionRefusedException("Quote missing or invalid at authorization for " + c.symbol());
        }
        // Positive looserBy means the approved stop moves farther from entry than the strategy's
        // structural stop. Tighter stops are valid; looser stops are accepted only within one tick
        // of rounding tolerance. BUY stops tighten upward; SELL stops tighten downward.
        BigDecimal looserBy = buy ? c.stopLoss().subtract(d.stopLoss()) : d.stopLoss().subtract(c.stopLoss());
        if (looserBy.compareTo(spec.tradeTickSize()) > 0) {
            problems.add("approved SL " + d.stopLoss() + " is looser than the candidate's structural SL " + c.stopLoss()
                    + " by " + looserBy.toPlainString() + " (tick tolerance " + spec.tradeTickSize().toPlainString() + ")");
        }
        BigDecimal live = buy ? spec.ask() : spec.bid();
        BigDecimal dist = d.entryPrice().subtract(d.stopLoss()).abs();
        BigDecimal dev = live.subtract(d.entryPrice()).abs();
        BigDecimal maxDev = dist.multiply(riskParameters.maxEntryDeviationFractionOfStop());
        if (dev.compareTo(maxDev) > 0) {
            problems.add("quote moved: live " + live + " vs approved entry " + d.entryPrice() + " deviation " + dev.toPlainString()
                    + " > " + maxDev.toPlainString());
        }
        BigDecimal liveRisk = live.subtract(d.stopLoss()).abs();
        BigDecimal liveReward = buy ? d.takeProfit().subtract(live) : live.subtract(d.takeProfit());
        if (liveRisk.signum() <= 0 || liveReward.compareTo(riskParameters.minRewardRisk().multiply(liveRisk)) < 0) {
            problems.add("at the live entry " + live + " the approved SL/TP give R:R below " + riskParameters.minRewardRisk());
        }
        BrokerAccount acc;
        try {
            acc = broker.account();
        } catch (RuntimeException e) {
            throw new ExecutionRefusedException("Account unavailable at authorization: " + e.getMessage());
        }
        String nowKey = acc.login() + "@" + acc.server();
        if (!accountKey.equals(nowKey)) problems.add("account changed from " + accountKey + " to " + nowKey);
        if (!"DEMO".equals(acc.tradeMode())) problems.add("account trade_mode is now " + acc.tradeMode());
        if (!acc.tradeAllowed()) problems.add("account trade_allowed=false");
        if (!acc.tradeExpert()) problems.add("account trade_expert=false");
        if (!problems.isEmpty()) {
            throw new ExecutionRefusedException("Authorization refused: " + String.join("; ", problems));
        }
        return new ExecutionAuthorization(c.id(), riskDecisionId, nowKey, d.symbol(), d.side(), d.volume(), d.stopLoss(), d.takeProfit(),
                d.entryPrice(), live, d.evaluatedAt(), now, now.plus(AUTHORIZATION_TTL));
    }

    /** The request must carry exactly the authorized values. */
    private static void requireMatches(ExecutionAuthorization a, Map<String, Object> request) {
        boolean ok = a.symbol().equals(request.get("symbol")) && a.side().name().equals(request.get("side"))
                && a.volume().compareTo(new BigDecimal((String) request.get("volume"))) == 0
                && a.stopLoss().compareTo(new BigDecimal((String) request.get("sl"))) == 0
                && a.takeProfit().compareTo(new BigDecimal((String) request.get("tp"))) == 0;
        if (!ok) {
            throw new ExecutionRefusedException("Order request does not match the authorization; refused.");
        }
    }

    private void requireKillSwitchReleased(String when) {
        KillSwitch.State ks;
        try {
            ks = killSwitch.state();
        } catch (RuntimeException e) {
            throw new ExecutionRefusedException("Kill switch unreadable " + when + ": " + e.getMessage());
        }
        if (ks == null || ks.engaged()) {
            throw new ExecutionRefusedException("Kill switch is ENGAGED " + when + ": " + (ks == null ? "no state" : ks.reason()));
        }
    }

    /** Null when the send may proceed, otherwise why it must not. */
    private String finalGate(ExecutionAuthorization a) {
        try {
            KillSwitch.State ks = killSwitch.state();
            if (ks == null || ks.engaged()) {
                return "Kill switch ENGAGED immediately before send" + (ks == null ? "." : ": " + ks.reason() + ".");
            }
        } catch (RuntimeException e) {
            return "Kill switch unreadable immediately before send: " + e.getMessage() + ".";
        }
        if (!clock.instant().isBefore(a.expiresAt())) {
            return "Execution authorization expired at " + a.expiresAt() + ".";
        }
        return null;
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
            String detail = String.join("; ", r.details() == null ? List.of() : r.details());
            lifecycle.transition(c, CandidateState.FAILED, status + " via " + via + ": " + detail
                    + (r.retcodeName() != null ? " (" + r.retcodeName() + ")" : ""),
                    "execution", Map.of("status", status));
            if ("BLOCKED".equals(status)) {
                notes.add("Execution BLOCKED via " + via + ": " + detail);
            }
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
            m.put("accountTradeAllowed", a.tradeAllowed());
            m.put("accountTradeExpert", a.tradeExpert());
            m.put("accountAllowed", "DEMO".equals(a.tradeMode()) && a.tradeAllowed() && a.tradeExpert()
                    && props.allowedAccounts().contains(a.login() + "@" + a.server()));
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
        // The reviewed prepare/confirm workflow is implemented, but execution remains deliberately disabled
        // until the full local integration is tested and the operator explicitly enables DEMO execution.
        m.put("confirmationFlowReady", true);
        m.put("executionPossible", false);
        m.put("executionBlockedReason", javaReady
                ? "Reviewed confirmation is available, but order sending remains disabled by the safety hold."
                : "Execution permissions, account checks, or kill-switch checks are not satisfied.");
        return m;
    }
}
