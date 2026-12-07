package com.loriginal.lft.execution;

import com.loriginal.lft.broker.BrokerAccount;
import com.loriginal.lft.broker.BrokerStateProvider;
import com.loriginal.lft.execution.ExecutionService.ExecutionRefusedException;
import com.loriginal.lft.execution.PythonExecutionClient.ExecutionResult;
import com.loriginal.lft.risk.api.KillSwitch;
import com.loriginal.lft.risk.api.RiskDecision;
import com.loriginal.lft.risk.api.TradeIntent;
import com.loriginal.lft.strategies.lifecycle.CandidateLifecycleService;
import com.loriginal.lft.strategies.lifecycle.CandidateLifecycleService.PreExecutionRisk;
import com.loriginal.lft.strategies.lifecycle.CandidateRepository;
import com.loriginal.lft.strategies.lifecycle.CandidateState;
import com.loriginal.lft.strategies.lifecycle.TradeCandidate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Risk-to-execution authorization with MOCKED broker and MOCKED Python execution client: no order is ever placed.
 * Proves every refusal happens before the client is called, idempotency, and safe handling of each outcome.
 */
class ExecutionServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-07T10:05:00Z");
    private static final String ACCOUNT = "116728040@MetaQuotes-Demo";

    private KillSwitch killSwitch;
    private CandidateLifecycleService lifecycle;
    private CandidateRepository repo;
    private BrokerStateProvider broker;
    private PythonExecutionClient client;
    private TradeCandidate candidate;

    @BeforeEach
    void setUp() {
        killSwitch = mock(KillSwitch.class);
        when(killSwitch.state()).thenReturn(new KillSwitch.State(false, "released for test", "test", NOW));
        lifecycle = mock(CandidateLifecycleService.class);
        repo = mock(CandidateRepository.class);
        when(lifecycle.repository()).thenReturn(repo);
        broker = mock(BrokerStateProvider.class);
        when(broker.account()).thenReturn(account("DEMO"));
        client = mock(PythonExecutionClient.class);
        candidate = candidate(CandidateState.RISK_APPROVED, NOW.plusSeconds(3000));
        when(lifecycle.require(candidate.id())).thenReturn(candidate);
        when(lifecycle.preExecutionRisk(candidate.id())).thenReturn(new PreExecutionRisk(candidate, decision(true), UUID.randomUUID()));
        when(repo.insertExecutionRequest(any(), any(), any(), anyString(), anyString(), any(), any(), any(), any(), any(), anyString(), any()))
                .thenReturn(true);
    }

    private static BrokerAccount account(String mode) {
        return new BrokerAccount(116728040L, "MetaQuotes-Demo", "MetaQuotes", "USD", new BigDecimal("100000"), new BigDecimal("100000"),
                BigDecimal.ZERO, new BigDecimal("100000"), null, 100, mode, true, true);
    }

    private static TradeCandidate candidate(CandidateState s, Instant expires) {
        return new TradeCandidate(UUID.fromString("3f2a8c10-0000-4000-8000-000000000001"), "trend-pullback-v1", "1.0.0", "{}",
                "EURUSD", "H1", NOW.minusSeconds(3900), NOW.minusSeconds(300), 1L, TradeIntent.Side.BUY, new BigDecimal("1.10250"),
                new BigDecimal("1.09985"), new BigDecimal("1.10780"), new BigDecimal("2.00"), "{}", s, expires, null, NOW, NOW);
    }

    private static RiskDecision decision(boolean ok) {
        return new RiskDecision(ok ? RiskDecision.Outcome.APPROVED : RiskDecision.Outcome.REJECTED, "EURUSD", TradeIntent.Side.BUY,
                ok ? new BigDecimal("0.94") : null, null, null, null, "USD", List.of(), ok ? List.of() : List.of("daily-loss: limit reached"),
                Map.of(), NOW);
    }

    private ExecutionService service(boolean enabled, String token, List<String> allowed) {
        return new ExecutionService(new ExecutionProperties(enabled, allowed, token, 10, 770001, 60), killSwitch, lifecycle, broker,
                client, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private ExecutionService enabled() {
        return service(true, "t0ken", List.of(ACCOUNT));
    }

    private static ExecutionResult result(String status, Boolean protectionVerified) {
        return new ExecutionResult("lft-3f2a8c10000040008000", status, 10009, "TRADE_RETCODE_DONE", null, 1L, 2L, 3L,
                new BigDecimal("0.94"), new BigDecimal("0.94"), new BigDecimal("1.10253"), new BigDecimal("1.09985"),
                new BigDecimal("1.10780"), protectionVerified, 1L, List.of());
    }

    // ── refusals: nothing is sent ──────────────────────────────────────────

    @Test
    void disabledByDefaultRefusesBeforeAnything() {
        assertThatThrownBy(() -> service(false, "t0ken", List.of(ACCOUNT)).execute(candidate.id(), "op"))
                .isInstanceOf(ExecutionRefusedException.class).hasMessageContaining("DISABLED");
        verifyNoInteractions(client, broker);
        verify(lifecycle, never()).preExecutionRisk(any());
    }

    @Test
    void missingTokenEngagedKillSwitchAndWrongStateAreRefused() {
        assertThatThrownBy(() -> service(true, "", List.of(ACCOUNT)).execute(candidate.id(), "op")).hasMessageContaining("token");
        when(killSwitch.state()).thenReturn(new KillSwitch.State(true, "operator stop", "op", NOW));
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op")).hasMessageContaining("Kill switch");
        when(killSwitch.state()).thenReturn(new KillSwitch.State(false, "r", "op", NOW));
        TradeCandidate created = candidate(CandidateState.CREATED, NOW.plusSeconds(3000));
        when(lifecycle.require(created.id())).thenReturn(created);
        assertThatThrownBy(() -> enabled().execute(created.id(), "op")).hasMessageContaining("only RISK_APPROVED");
        verifyNoInteractions(client);
    }

    @Test
    void expiredSignalIsRefused() {
        TradeCandidate old = candidate(CandidateState.RISK_APPROVED, NOW.minusSeconds(1));
        when(lifecycle.require(old.id())).thenReturn(old);
        assertThatThrownBy(() -> enabled().execute(old.id(), "op")).hasMessageContaining("expired");
        verifyNoInteractions(client);
    }

    @Test
    void realOrNonAllowListedAccountsAreRefused() {
        when(broker.account()).thenReturn(account("REAL"));
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op")).hasMessageContaining("only DEMO");
        when(broker.account()).thenReturn(account("DEMO"));
        assertThatThrownBy(() -> service(true, "t0ken", List.of("1@Other-Server")).execute(candidate.id(), "op"))
                .hasMessageContaining("allowed-accounts");
        verifyNoInteractions(client);
    }

    @Test
    void freshRiskRejectionBlocksExecution() {
        when(lifecycle.preExecutionRisk(candidate.id())).thenReturn(new PreExecutionRisk(candidate, decision(false), UUID.randomUUID()));
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op")).hasMessageContaining("Pre-execution risk check REJECTED");
        verifyNoInteractions(client);
    }

    @Test
    void secondRequestForTheSameCandidateIsRefusedIdempotently() {
        when(repo.insertExecutionRequest(any(), any(), any(), anyString(), anyString(), any(), any(), any(), any(), any(), anyString(), any()))
                .thenReturn(false);
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op")).hasMessageContaining("idempotency");
        verifyNoInteractions(client);
    }

    // ── outcomes (mocked client) ───────────────────────────────────────────

    @Test
    void verifiedFillBecomesExecutedWithTheFreshRiskVolumeAndDeterministicClientId() {
        when(client.send(any(), eq("t0ken"))).thenReturn(result("FILLED", true));
        enabled().execute(candidate.id(), "op");

        verify(client).send(org.mockito.ArgumentMatchers.argThat(m -> "0.94".equals(m.get("volume"))
                && "lft-3f2a8c10000040008000".equals(m.get("client_order_id")) && "1.09985".equals(m.get("sl"))
                && "1.1078".equals(m.get("tp"))), eq("t0ken"));
        verify(lifecycle).transition(eq(candidate), eq(CandidateState.EXECUTION_PENDING), anyString(), eq("op"), any());
        verify(lifecycle).transition(any(), eq(CandidateState.EXECUTED), anyString(), eq("execution"), any());
        verify(killSwitch, never()).engage(anyString(), anyString());
    }

    @Test
    void fillWithoutVerifiedProtectionEngagesTheKillSwitch() {
        when(client.send(any(), anyString())).thenReturn(result("FILLED", false));
        ExecutionService.ExecutionOutcome o = enabled().execute(candidate.id(), "op");
        verify(killSwitch).engage(org.mockito.ArgumentMatchers.contains("no verified SL/TP"), eq("execution"));
        assertThat(o.notes()).anyMatch(n -> n.contains("Kill switch ENGAGED"));
    }

    @Test
    void rejectedOrderFailsTheCandidate() {
        when(client.send(any(), anyString())).thenReturn(result("REJECTED", false));
        enabled().execute(candidate.id(), "op");
        verify(lifecycle).transition(any(), eq(CandidateState.FAILED), anyString(), eq("execution"), any());
    }

    @Test
    void uncertainOutcomeStaysPendingAndIsNeverResent() {
        when(client.send(any(), anyString())).thenReturn(ExecutionResult.local("x", "UNCERTAIN", "timeout"));
        ExecutionService.ExecutionOutcome o = enabled().execute(candidate.id(), "op");
        assertThat(o.notes()).anyMatch(n -> n.contains("stays EXECUTION_PENDING"));
        verify(lifecycle, never()).transition(any(), eq(CandidateState.FAILED), anyString(), anyString(), any());
        verify(lifecycle, never()).transition(any(), eq(CandidateState.EXECUTED), anyString(), anyString(), any());
        verify(client, org.mockito.Mockito.times(1)).send(any(), anyString());
    }

    @Test
    void resolveUsesLookupOnlyAndWaitsBeforeDeclaringNotFound() {
        TradeCandidate pending = candidate(CandidateState.EXECUTION_PENDING, NOW.plusSeconds(3000));
        when(lifecycle.require(pending.id())).thenReturn(pending);
        when(repo.executionRequestId(pending.clientOrderId())).thenReturn(java.util.Optional.of(UUID.randomUUID()));
        when(client.lookup(eq(pending.clientOrderId()), anyString())).thenReturn(ExecutionResult.local(pending.clientOrderId(), "NOT_FOUND", "none"));

        ExecutionService.ExecutionOutcome o = enabled().resolve(pending.id(), "op"); // updatedAt == NOW: too early
        assertThat(o.notes()).anyMatch(n -> n.contains("No order was resent"));
        verify(client, never()).send(any(), anyString());
        verify(lifecycle, never()).transition(any(), any(), anyString(), anyString(), any());
    }
}
