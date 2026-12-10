package com.loriginal.lft.execution;

import com.loriginal.lft.broker.BrokerAccount;
import com.loriginal.lft.broker.BrokerStateProvider;
import com.loriginal.lft.broker.SymbolSpec;
import com.loriginal.lft.execution.ExecutionService.ExecutionRefusedException;
import com.loriginal.lft.execution.PythonExecutionClient.ExecutionResult;
import com.loriginal.lft.risk.RiskParameters;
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
import org.mockito.ArgumentCaptor;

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
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Risk-to-execution authorization with MOCKED broker and MOCKED Python execution client: no order is ever placed.
 * Proves every refusal happens before the client is called, the short-lived authorization matches symbol, side,
 * SL, TP and volume, the kill switch is re-read before the send, and idempotency holds.
 */
class ExecutionServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-07T10:05:00Z");
    private static final String ACCOUNT = "116728040@MetaQuotes-Demo";
    private static final UUID DECISION_ID = UUID.randomUUID();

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
        when(broker.symbolSpec("EURUSD")).thenReturn(quote("1.10240", "1.10250"));
        client = mock(PythonExecutionClient.class);
        candidate = candidate(CandidateState.RISK_APPROVED, NOW.plusSeconds(3000));
        when(lifecycle.require(candidate.id())).thenReturn(candidate);
        when(lifecycle.preExecutionRisk(candidate.id())).thenReturn(new PreExecutionRisk(candidate, approval(), DECISION_ID));
        when(repo.insertExecutionRequest(any(), any(), any(), anyString(), anyString(), any(), any(), any(), any(), any(), anyString(), any()))
                .thenReturn(true);
    }

    private static BrokerAccount account(String mode) {
        return account(mode, true, true);
    }

    private static BrokerAccount account(String mode, boolean tradeAllowed, boolean tradeExpert) {
        return new BrokerAccount(116728040L, "MetaQuotes-Demo", "MetaQuotes", "USD", new BigDecimal("100000"), new BigDecimal("100000"),
                BigDecimal.ZERO, new BigDecimal("100000"), null, 100, mode, tradeAllowed, tradeExpert);
    }

    /** Live EURUSD quote (tick 0.00001, stops level 0). */
    private static SymbolSpec quote(String bid, String ask) {
        return new SymbolSpec("EURUSD", 5, new BigDecimal("0.00001"), new BigDecimal("0.00001"), BigDecimal.ONE, BigDecimal.ONE,
                BigDecimal.ONE, new BigDecimal("100000"), new BigDecimal("0.01"), new BigDecimal("100"), new BigDecimal("0.01"),
                "EUR", "USD", "EUR", 0, 0, 10, "FULL", 1, new BigDecimal(bid), new BigDecimal(ask), 1_796_810_400_000L);
    }

    private static TradeCandidate candidate(CandidateState s, Instant expires) {
        return new TradeCandidate(UUID.fromString("3f2a8c10-0000-4000-8000-000000000001"), "trend-pullback-v1", "1.1.0", "{}",
                "EURUSD", "H1", NOW.minusSeconds(3900), NOW.minusSeconds(300), 1L, TradeIntent.Side.BUY, new BigDecimal("1.10250"),
                new BigDecimal("1.09985"), new BigDecimal("1.10780"), new BigDecimal("2.00"), "{}", s, expires, null, NOW, NOW);
    }

    /** The PRE_EXECUTION approval: only its entry, SL, TP and volume may be sent. */
    private static RiskDecision approval() {
        return new RiskDecision(RiskDecision.Outcome.APPROVED, "EURUSD", TradeIntent.Side.BUY, new BigDecimal("0.94"),
                new BigDecimal("100.00"), new BigDecimal("0.10"), new BigDecimal("2.00"), "USD", List.of(), List.of(), Map.of(), NOW, new BigDecimal("1.10250"),
                new BigDecimal("1.09985"), new BigDecimal("1.10780"));
    }

    private static RiskDecision rejected() {
        return new RiskDecision(RiskDecision.Outcome.REJECTED, "EURUSD", TradeIntent.Side.BUY, null, null, null, null, "USD",
                List.of(), List.of("daily-loss: limit reached"), Map.of(), NOW, null, null, null);
    }

    /** A decision that does not match this candidate. */
    private static RiskDecision mismatched(String symbol, TradeIntent.Side side, BigDecimal sl, BigDecimal tp, BigDecimal entry,
                                          Instant evaluatedAt) {
        return new RiskDecision(RiskDecision.Outcome.APPROVED, symbol, side, new BigDecimal("0.94"), null, null, null, "USD",
                List.of(), List.of(), Map.of(), evaluatedAt, entry, sl, tp);
    }

    private ExecutionService service(boolean enabled, String token, List<String> allowed) {
        return new ExecutionService(new ExecutionProperties(enabled, allowed, token, 10, 770001, 60), killSwitch, lifecycle, broker,
                client, Clock.fixed(NOW, ZoneOffset.UTC), RiskParameters.defaults());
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
    void accountTradingPermissionsMustBeExplicitlyEnabled() {
        when(broker.account()).thenReturn(account("DEMO", false, true));
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op")).hasMessageContaining("trade_allowed");
        when(broker.account()).thenReturn(account("DEMO", true, false));
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op")).hasMessageContaining("trade_expert");
        verifyNoInteractions(client);
        verify(lifecycle, never()).preExecutionRisk(any());
    }

    @Test
    void accountTradingPermissionsAreRecheckedAtAuthorization() {
        when(broker.account()).thenReturn(account("DEMO"), account("DEMO", true, false));
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op"))
                .hasMessageContaining("Authorization refused").hasMessageContaining("trade_expert");
        verifyNoInteractions(client);
    }

    @Test
    void freshRiskRejectionBlocksExecution() {
        when(lifecycle.preExecutionRisk(candidate.id())).thenReturn(new PreExecutionRisk(candidate, rejected(), DECISION_ID));
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op")).hasMessageContaining("Pre-execution risk check REJECTED");
        verifyNoInteractions(client);
    }

    // ── authorization (requirement G) ────────────────────────────────────────

    @Test
    void approvalForAnotherSymbolSideOrWithMissingLevelsDoesNotAuthorizeThisOrder() {
        when(lifecycle.preExecutionRisk(candidate.id())).thenReturn(new PreExecutionRisk(candidate,
                mismatched("GBPUSD", TradeIntent.Side.BUY, new BigDecimal("1.09985"), new BigDecimal("1.10780"),
                        new BigDecimal("1.10250"), NOW), DECISION_ID));
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op"))
                .hasMessageContaining("does not authorize").hasMessageContaining("symbol");

        when(lifecycle.preExecutionRisk(candidate.id())).thenReturn(new PreExecutionRisk(candidate,
                mismatched("EURUSD", TradeIntent.Side.SELL, new BigDecimal("1.09985"), new BigDecimal("1.10780"),
                        new BigDecimal("1.10250"), NOW), DECISION_ID));
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op"))
                .hasMessageContaining("does not authorize").hasMessageContaining("side");

        // approval without the validated entry/SL/TP
        when(lifecycle.preExecutionRisk(candidate.id())).thenReturn(new PreExecutionRisk(candidate,
                mismatched("EURUSD", TradeIntent.Side.BUY, null, null, null, NOW), DECISION_ID));
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op"))
                .hasMessageContaining("does not authorize").hasMessageContaining("validated entry/SL/TP");
        verifyNoInteractions(client);
    }

    @Test
    void staleApprovalDoesNotAuthorize() {
        when(lifecycle.preExecutionRisk(candidate.id())).thenReturn(new PreExecutionRisk(candidate,
                mismatched("EURUSD", TradeIntent.Side.BUY, new BigDecimal("1.09985"), new BigDecimal("1.10780"),
                        new BigDecimal("1.10250"), NOW.minusSeconds(60)), DECISION_ID));
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op"))
                .hasMessageContaining("does not authorize").hasMessageContaining("within 10 s");
        verifyNoInteractions(client);
    }

    @Test
    void approvedStopLooserThanTheStructuralStopIsRefused() {
        when(lifecycle.preExecutionRisk(candidate.id())).thenReturn(new PreExecutionRisk(candidate,
                mismatched("EURUSD", TradeIntent.Side.BUY, new BigDecimal("1.09800"), new BigDecimal("1.10780"),
                        new BigDecimal("1.10250"), NOW), DECISION_ID));
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op"))
                .hasMessageContaining("Authorization refused").hasMessageContaining("structural SL");
        verifyNoInteractions(client);
    }

    @Test
    void tighterApprovedStopThanTheStructuralStopIsAllowed() {
        when(lifecycle.preExecutionRisk(candidate.id())).thenReturn(new PreExecutionRisk(candidate,
                mismatched("EURUSD", TradeIntent.Side.BUY, new BigDecimal("1.10000"), new BigDecimal("1.10780"),
                        new BigDecimal("1.10250"), NOW), DECISION_ID));
        when(client.send(any(), anyString())).thenReturn(result("REJECTED", false));

        ExecutionService.ExecutionOutcome outcome = enabled().execute(candidate.id(), "op");

        assertThat(outcome.result().status()).isEqualTo("REJECTED");
        @SuppressWarnings({ "unchecked", "rawtypes" })
        ArgumentCaptor<Map> request = ArgumentCaptor.forClass(Map.class);
        verify(client).send(request.capture(), eq("t0ken"));
        assertThat(request.getValue().get("sl")).isEqualTo("1.1");
    }

    @Test
    void quoteMovedAfterApprovalIsRefused() {
        when(broker.symbolSpec("EURUSD")).thenReturn(quote("1.10490", "1.10500"));
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op"))
                .hasMessageContaining("Authorization refused").hasMessageContaining("quote moved");
        verifyNoInteractions(client);
    }

    @Test
    void quoteUnavailableAtAuthorizationIsRefused() {
        when(broker.symbolSpec("EURUSD")).thenThrow(new RuntimeException("python down"));
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op")).hasMessageContaining("Quote unavailable");
        verifyNoInteractions(client);
    }

    @Test
    void accountModeChangedAfterTheFirstReadIsRefused() {
        when(broker.account()).thenReturn(account("DEMO"), account("REAL"));
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op"))
                .hasMessageContaining("Authorization refused").hasMessageContaining("trade_mode");
        verifyNoInteractions(client);
    }

    @Test
    void killSwitchEngagedAfterApprovalRefusesBeforeAnythingIsRecorded() {
        when(killSwitch.state()).thenReturn(new KillSwitch.State(false, "released", "op", NOW),
                new KillSwitch.State(true, "operator hit the switch", "op", NOW));
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op"))
                .hasMessageContaining("Kill switch is ENGAGED before recording");
        verify(repo, never()).insertExecutionRequest(any(), any(), any(), anyString(), anyString(), any(), any(), any(), any(),
                any(), anyString(), any());
        verify(lifecycle, never()).transition(any(), any(), anyString(), anyString(), any());
        verifyNoInteractions(client);
    }

    @Test
    void killSwitchUnreadableBeforeRecordingIsRefused() {
        when(killSwitch.state()).thenReturn(new KillSwitch.State(false, "released", "op", NOW))
                .thenThrow(new IllegalStateException("db down"));
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op"))
                .hasMessageContaining("Kill switch unreadable before recording");
        verifyNoInteractions(client);
    }

    @Test
    void killSwitchEngagedAtTheFinalGateSendsNothingAndFailsTheCandidate() {
        when(killSwitch.state()).thenReturn(new KillSwitch.State(false, "released", "op", NOW),
                new KillSwitch.State(false, "released", "op", NOW),
                new KillSwitch.State(true, "switched between approval and send", "op", NOW));
        ExecutionService.ExecutionOutcome o = enabled().execute(candidate.id(), "op");
        verifyNoInteractions(client);
        verify(lifecycle).transition(any(), eq(CandidateState.FAILED),
                argThat((String r) -> r.contains("Kill switch ENGAGED")), eq("execution"), any());
        assertThat(o.notes()).anyMatch(n -> n.contains("Kill switch ENGAGED"));
    }

    @Test
    void killSwitchUnreadableAtTheFinalGateSendsNothing() {
        when(killSwitch.state()).thenReturn(new KillSwitch.State(false, "released", "op", NOW),
                new KillSwitch.State(false, "released", "op", NOW))
                .thenThrow(new IllegalStateException("db down"));
        enabled().execute(candidate.id(), "op");
        verifyNoInteractions(client);
        verify(lifecycle).transition(any(), eq(CandidateState.FAILED),
                argThat((String r) -> r.contains("unreadable")), eq("execution"), any());
    }

    @Test
    void secondRequestForTheSameCandidateIsRefusedIdempotently() {
        when(repo.insertExecutionRequest(any(), any(), any(), anyString(), anyString(), any(), any(), any(), any(), any(), anyString(), any()))
                .thenReturn(false);
        assertThatThrownBy(() -> enabled().execute(candidate.id(), "op")).hasMessageContaining("idempotency");
        verifyNoInteractions(client);
    }

    // ── reviewed preview / confirmation ─────────────────────────────────────

    @Test
    void prepareReturnsExactPreviewWithoutRecordingOrSending() {
        ExecutionService.ExecutionPreview preview = enabled().prepare(candidate.id(), "op");

        assertThat(preview.confirmationToken()).isNotBlank();
        assertThat(preview.expiresAt()).isEqualTo(NOW.plusSeconds(60));
        assertThat(preview.account()).isEqualTo(ACCOUNT);
        assertThat(preview.accountMode()).isEqualTo("DEMO");
        assertThat(preview.symbol()).isEqualTo("EURUSD");
        assertThat(preview.side()).isEqualTo("BUY");
        assertThat(preview.volume()).isEqualByComparingTo("0.94");
        assertThat(preview.approvedEntry()).isEqualByComparingTo("1.10250");
        assertThat(preview.liveEntry()).isEqualByComparingTo("1.10250");
        assertThat(preview.stopLoss()).isEqualByComparingTo("1.09985");
        assertThat(preview.takeProfit()).isEqualByComparingTo("1.10780");
        assertThat(preview.riskAmount()).isEqualByComparingTo("100.00");
        assertThat(preview.riskPercent()).isEqualByComparingTo("0.10");
        assertThat(preview.rewardRisk()).isEqualByComparingTo("2.00");
        verify(repo, never()).insertExecutionRequest(any(), any(), any(), anyString(), anyString(), any(), any(), any(), any(), any(), anyString(), any());
        verify(lifecycle, never()).transition(any(), any(), anyString(), anyString(), any());
        verifyNoInteractions(client);
    }

    @Test
    void confirmationConsumesPreviewAndSendsOnlyAfterExactRevalidation() {
        when(client.send(any(), anyString())).thenReturn(result("FILLED", true));
        ExecutionService service = enabled();
        ExecutionService.ExecutionPreview preview = service.prepare(candidate.id(), "op");

        ExecutionService.ExecutionOutcome outcome = service.confirm(candidate.id(), preview.confirmationToken(), "op");

        assertThat(outcome.result().status()).isEqualTo("FILLED");
        verify(client, times(1)).send(any(), eq("t0ken"));
        assertThatThrownBy(() -> service.confirm(candidate.id(), preview.confirmationToken(), "op"))
                .hasMessageContaining("missing, expired or already used");
        verify(client, times(1)).send(any(), eq("t0ken"));
    }

    @Test
    void confirmationAllowsFreshDecisionRowIdWhenAllReviewedValuesAreUnchanged() {
        when(client.send(any(), anyString())).thenReturn(result("FILLED", true));
        ExecutionService service = enabled();
        ExecutionService.ExecutionPreview preview = service.prepare(candidate.id(), "op");
        when(lifecycle.preExecutionRisk(candidate.id())).thenReturn(
                new PreExecutionRisk(candidate, approval(), UUID.randomUUID()),
                new PreExecutionRisk(candidate, approval(), UUID.randomUUID()));

        ExecutionService.ExecutionOutcome outcome = service.confirm(candidate.id(), preview.confirmationToken(), "op");

        assertThat(outcome.result().status()).isEqualTo("FILLED");
        verify(client, times(1)).send(any(), eq("t0ken"));
    }

    @Test
    void confirmationRefusesWhenLiveQuoteChangesAfterReview() {
        ExecutionService service = enabled();
        ExecutionService.ExecutionPreview preview = service.prepare(candidate.id(), "op");
        when(broker.symbolSpec("EURUSD")).thenReturn(quote("1.10250", "1.10260"));

        assertThatThrownBy(() -> service.confirm(candidate.id(), preview.confirmationToken(), "op"))
                .hasMessageContaining("quote moved");
        verifyNoInteractions(client);
    }

    @Test
    void confirmationTokenIsBoundToActorAndCandidateAndCannotBeReused() {
        ExecutionService service = enabled();
        ExecutionService.ExecutionPreview preview = service.prepare(candidate.id(), "op");
        assertThatThrownBy(() -> service.confirm(candidate.id(), preview.confirmationToken(), "another-user"))
                .hasMessageContaining("does not belong");
        assertThatThrownBy(() -> service.confirm(candidate.id(), preview.confirmationToken(), "op"))
                .hasMessageContaining("missing, expired or already used");
        verifyNoInteractions(client);
    }

    @Test
    void prepareRefusesWhenCashRiskMetricsAreMissing() {
        when(lifecycle.preExecutionRisk(candidate.id())).thenReturn(new PreExecutionRisk(candidate, approvalWithoutRiskMetrics(), DECISION_ID));
        assertThatThrownBy(() -> enabled().prepare(candidate.id(), "op"))
                .hasMessageContaining("missing a positive cash risk");
        verifyNoInteractions(client);
        verify(repo, never()).insertExecutionRequest(any(), any(), any(), anyString(), anyString(), any(), any(), any(), any(), any(), anyString(), any());
    }

    private static RiskDecision approvalWithoutRiskMetrics() {
        return new RiskDecision(RiskDecision.Outcome.APPROVED, "EURUSD", TradeIntent.Side.BUY, new BigDecimal("0.94"),
                null, null, null, "USD", List.of(), List.of(), Map.of(), NOW, new BigDecimal("1.10250"),
                new BigDecimal("1.09985"), new BigDecimal("1.10780"));
    }

    // ── outcomes (mocked client) ───────────────────────────────────────────

    @Test
    @SuppressWarnings({ "unchecked", "rawtypes" })
    void verifiedFillSendsExactlyTheAuthorizedLevelsVolumeAndExpectedPrice() {
        when(client.send(any(), eq("t0ken"))).thenReturn(result("FILLED", true));
        enabled().execute(candidate.id(), "op");

        ArgumentCaptor<Map> cap = ArgumentCaptor.forClass(Map.class);
        verify(client).send(cap.capture(), eq("t0ken"));
        Map<String, Object> sent = (Map<String, Object>) cap.getValue();
        assertThat(sent.get("volume")).isEqualTo("0.94");
        assertThat(sent.get("sl")).isEqualTo("1.09985");
        assertThat(sent.get("tp")).isEqualTo("1.1078");
        assertThat(sent.get("expected_price")).isEqualTo("1.1025");
        assertThat(sent.get("client_order_id")).isEqualTo("lft-3f2a8c10000040008000");

        ArgumentCaptor<Map> audit = ArgumentCaptor.forClass(Map.class);
        verify(lifecycle).transition(eq(candidate), eq(CandidateState.EXECUTION_PENDING), anyString(), eq("op"), audit.capture());
        Map<String, Object> payload = (Map<String, Object>) audit.getValue();
        assertThat(payload.get("authorization")).isEqualTo("ISSUED");
        assertThat(payload).containsKeys("riskDecisionId", "volume", "stopLoss", "takeProfit", "approvedEntry", "expiresAt");
        verify(lifecycle).transition(any(), eq(CandidateState.EXECUTED), anyString(), eq("execution"), any());
        verify(killSwitch, never()).engage(anyString(), anyString());
    }

    @Test
    void fillWithoutVerifiedProtectionEngagesTheKillSwitch() {
        when(client.send(any(), anyString())).thenReturn(result("FILLED", false));
        ExecutionService.ExecutionOutcome o = enabled().execute(candidate.id(), "op");
        verify(killSwitch).engage(argThat((String r) -> r.contains("verified SL/TP")), eq("execution"));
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
        verify(client, times(1)).send(any(), anyString());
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
