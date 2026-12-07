package com.loriginal.lft.strategies.lifecycle;

import com.loriginal.lft.risk.api.RiskDecision;
import com.loriginal.lft.risk.api.RiskGateway;
import com.loriginal.lft.risk.api.TradeIntent;
import com.loriginal.lft.strategies.data.LiveMarketSnapshotProvider;
import com.loriginal.lft.strategies.engine.StrategyDecision;
import com.loriginal.lft.strategies.engine.StrategyDecision.CandleRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Candidate lifecycle: strategy CANDIDATE → persisted CREATED → risk gateway → RISK_APPROVED / RISK_REJECTED →
 * (execution) → EXECUTED / FAILED, or EXPIRED / CANCELLED. Every transition is a compare-and-set on the candidate
 * plus an append-only event; risk decisions are stored immutably.
 *
 * <p>Duplicates: one candidate per (strategy, symbol, signal timeframe, signal bar), enforced by a unique constraint.
 * Expiry: a candidate expires when the next signal-timeframe bar closes (its signal is then superseded).</p>
 */
@Service
public class CandidateLifecycleService {

    private static final Logger log = LoggerFactory.getLogger(CandidateLifecycleService.class);

    private final CandidateRepository repo;
    private final RiskGateway riskGateway;
    private final Clock clock;

    public CandidateLifecycleService(CandidateRepository repo, RiskGateway riskGateway, Clock clock) {
        this.repo = repo;
        this.riskGateway = riskGateway;
        this.clock = clock;
    }

    /** Persist a strategy CANDIDATE. Returns empty if this signal bar already produced a candidate. */
    @Transactional
    public Optional<TradeCandidate> create(StrategyDecision d, Map<String, Object> strategyParameters, UUID scanRunId) {
        if (d.status() != StrategyDecision.Status.CANDIDATE || d.direction() == StrategyDecision.Direction.NONE) {
            throw new IllegalArgumentException("Only strategy CANDIDATE decisions with a direction can be persisted.");
        }
        CandleRef bar = d.candles().get(d.signalTimeframe());
        Long tf = LiveMarketSnapshotProvider.TF_SECONDS.get(d.signalTimeframe());
        if (bar == null || tf == null || d.entryReference() == null || d.stopLoss() == null || d.takeProfit() == null) {
            throw new IllegalArgumentException("Candidate lacks its signal bar, timeframe or price levels.");
        }
        Instant now = clock.instant();
        TradeCandidate c = new TradeCandidate(UUID.randomUUID(), d.strategyId(), d.strategyVersion(), repo.toJson(strategyParameters),
                d.symbol(), d.signalTimeframe(), bar.openTimeUtc(), bar.closeTimeUtc(), bar.serverTimeRaw(),
                TradeIntent.Side.valueOf(d.direction().name()), d.entryReference(), d.stopLoss(), d.takeProfit(), d.riskReward(),
                repo.toJson(d), CandidateState.CREATED, bar.closeTimeUtc().plusSeconds(tf), scanRunId, now, now);
        if (!repo.insertIfAbsent(c)) {
            log.info("Duplicate signal ignored: {} {} {} bar {}", d.strategyId(), d.symbol(), d.signalTimeframe(), bar.openTimeUtc());
            return Optional.empty();
        }
        repo.insertEvent(c.id(), null, CandidateState.CREATED, d.direction() + " candidate from " + d.strategyId() + " "
                + d.strategyVersion() + " on the " + d.signalTimeframe() + " bar " + bar.openTimeUtc(), "strategy", Map.of(
                "reasons", d.reasons()), now);
        return Optional.of(c);
    }

    /** Submit a CREATED candidate to the central risk gateway and record the decision. */
    @Transactional
    public TradeCandidate evaluateRisk(UUID id) {
        TradeCandidate c = require(id);
        Instant now = clock.instant();
        if (c.state() != CandidateState.CREATED) {
            throw new IllegalStateException("Candidate " + id + " is " + c.state() + ", not CREATED.");
        }
        if (!now.isBefore(c.expiresAt())) {
            transition(c, CandidateState.EXPIRED, "Signal superseded: the next " + c.signalTimeframe() + " bar closed at "
                    + c.expiresAt() + " before risk evaluation.", "lifecycle", null);
            return require(id);
        }
        RiskDecision d = riskGateway.evaluate(repo.intentOf(c));
        UUID decisionId = repo.insertRiskDecision(c.id(), "CANDIDATE", d, now);
        CandidateState next = d.approved() ? CandidateState.RISK_APPROVED : CandidateState.RISK_REJECTED;
        transition(c, next, d.approved() ? "Risk approved: volume " + d.volume() + ", risk " + d.riskPercent() + "%"
                : "Risk rejected: " + String.join("; ", d.reasons()), "risk-gateway", Map.of("riskDecisionId", decisionId.toString()));
        return require(id);
    }

    /**
     * Fresh risk evaluation immediately before execution (stored with purpose PRE_EXECUTION). The gateway prepares
     * the intent against the live quote; the returned decision's entry, SL, TP and volume are the only values
     * execution may send.
     */
    @Transactional
    public PreExecutionRisk preExecutionRisk(UUID id) {
        TradeCandidate c = require(id);
        RiskDecision d = riskGateway.evaluate(repo.intentOf(c));
        UUID decisionId = repo.insertRiskDecision(c.id(), "PRE_EXECUTION", d, clock.instant());
        return new PreExecutionRisk(c, d, decisionId);
    }

    public record PreExecutionRisk(TradeCandidate candidate, RiskDecision decision, UUID riskDecisionId) {
    }

    @Transactional
    public TradeCandidate cancel(UUID id, String reason, String actor) {
        TradeCandidate c = require(id);
        if (!c.state().canMoveTo(CandidateState.CANCELLED)) {
            throw new IllegalStateException("Candidate " + id + " is " + c.state() + " and cannot be cancelled.");
        }
        transition(c, CandidateState.CANCELLED, "Cancelled: " + (reason == null || reason.isBlank() ? "no reason given" : reason), actor, null);
        return require(id);
    }

    /** Expire every open candidate whose signal bar has been superseded. Returns the number expired. */
    @Transactional
    public int expireDue() {
        Instant now = clock.instant();
        int n = 0;
        for (TradeCandidate c : repo.dueForExpiry(now)) {
            if (transitionIfStill(c, CandidateState.EXPIRED, "Signal superseded: the next " + c.signalTimeframe()
                    + " bar closed at " + c.expiresAt() + ".", "lifecycle", null)) {
                n++;
            }
        }
        return n;
    }

    /** Used by the execution service; compare-and-set with an audited event. */
    @Transactional
    public void transition(TradeCandidate c, CandidateState to, String reason, String actor, Map<String, Object> payload) {
        if (!transitionIfStill(c, to, reason, actor, payload)) {
            throw new IllegalStateException("Candidate " + c.id() + " changed concurrently; expected " + c.state());
        }
    }

    private boolean transitionIfStill(TradeCandidate c, CandidateState to, String reason, String actor, Map<String, Object> payload) {
        if (!c.state().canMoveTo(to)) {
            throw new IllegalStateException("Illegal transition " + c.state() + " -> " + to + " for candidate " + c.id());
        }
        Instant now = clock.instant();
        if (!repo.updateState(c.id(), c.state(), to, now)) return false;
        repo.insertEvent(c.id(), c.state(), to, reason, actor, payload, now);
        return true;
    }

    public TradeCandidate require(UUID id) {
        return repo.find(id).orElseThrow(() -> new IllegalArgumentException("Candidate not found: " + id));
    }

    public List<TradeCandidate> list(CandidateState state, int limit) {
        return repo.list(state, Math.max(1, Math.min(limit, 500)));
    }

    public CandidateRepository repository() {
        return repo;
    }
}
