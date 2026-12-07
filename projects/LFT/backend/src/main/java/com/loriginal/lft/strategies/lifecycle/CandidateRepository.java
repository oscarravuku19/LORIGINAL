package com.loriginal.lft.strategies.lifecycle;

import com.loriginal.lft.risk.api.RiskDecision;
import com.loriginal.lft.risk.api.TradeIntent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * JDBC persistence for the lifecycle and audit tables (V10, test environment). Audit tables are append-only
 * (enforced by database triggers); this class only INSERTs into them.
 */
@Repository
public class CandidateRepository {

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public CandidateRepository(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    String toJson(Object o) {
        return json.writeValueAsString(o);
    }

    /**
     * The candidate as a trade intent, including the strategy's preparation hints (reward:risk target and maximum stop
     * distance) read from the stored strategy decision. Missing or unreadable hints stay null; the preparer then
     * rejects (fails closed) rather than guessing.
     */
    public TradeIntent intentOf(TradeCandidate c) {
        TradeIntent base = c.toIntent();
        try {
            tools.jackson.databind.JsonNode ind = json.readTree(c.strategyDecisionJson()).path("indicators");
            return base.withHints(decimal(ind, com.loriginal.lft.risk.TradeIntents.REWARD_RISK_TARGET_KEY),
                    decimal(ind, com.loriginal.lft.risk.TradeIntents.MAX_STOP_DISTANCE_KEY));
        } catch (RuntimeException e) {
            return base;
        }
    }

    private static BigDecimal decimal(tools.jackson.databind.JsonNode node, String key) {
        tools.jackson.databind.JsonNode v = node.get(key);
        if (v == null || !v.isNumber()) {
            return null;
        }
        return new BigDecimal(v.toString());
    }

    // ── candidates ───────────────────────────────────────────────────────────

    /** Insert unless the same (strategy, symbol, timeframe, signal bar) exists. Returns false on duplicate. */
    public boolean insertIfAbsent(TradeCandidate c) {
        int n = jdbc.update("""
                INSERT INTO strategies.trade_candidates (id, strategy_id, strategy_version, strategy_parameters, symbol,
                    signal_timeframe, signal_bar_open_utc, signal_bar_close_utc, signal_bar_raw, direction, entry_reference,
                    stop_loss, take_profit, risk_reward, strategy_decision, state, expires_at, scan_run_id, created_at, updated_at)
                VALUES (?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?)
                ON CONFLICT ON CONSTRAINT uq_candidate_signal DO NOTHING
                """,
                c.id(), c.strategyId(), c.strategyVersion(), c.strategyParametersJson(), c.symbol(), c.signalTimeframe(),
                ts(c.signalBarOpenUtc()), ts(c.signalBarCloseUtc()), c.signalBarRaw(), c.direction().name(), c.entryReference(),
                c.stopLoss(), c.takeProfit(), c.riskReward(), c.strategyDecisionJson(), c.state().name(), ts(c.expiresAt()),
                c.scanRunId(), ts(c.createdAt()), ts(c.updatedAt()));
        return n == 1;
    }

    /** Compare-and-set state change. Returns false if the candidate was not in {@code from}. */
    public boolean updateState(UUID id, CandidateState from, CandidateState to, Instant now) {
        return jdbc.update("UPDATE strategies.trade_candidates SET state = ?, updated_at = ? WHERE id = ? AND state = ?",
                to.name(), ts(now), id, from.name()) == 1;
    }

    public void insertEvent(UUID candidateId, CandidateState from, CandidateState to, String reason, String actor,
                            Object payload, Instant now) {
        jdbc.update("""
                INSERT INTO strategies.candidate_events (candidate_id, seq, from_state, to_state, reason, actor, payload, created_at)
                VALUES (?, (SELECT COALESCE(MAX(seq), 0) + 1 FROM strategies.candidate_events WHERE candidate_id = ?),
                        ?, ?, ?, ?, ?::jsonb, ?)
                """, candidateId, candidateId, from == null ? null : from.name(), to.name(), reason, actor,
                payload == null ? null : toJson(payload), ts(now));
    }

    public Optional<TradeCandidate> find(UUID id) {
        return jdbc.query("SELECT * FROM strategies.trade_candidates WHERE id = ?", CANDIDATE, id).stream().findFirst();
    }

    public List<TradeCandidate> list(CandidateState state, int limit) {
        if (state == null) {
            return jdbc.query("SELECT * FROM strategies.trade_candidates ORDER BY created_at DESC LIMIT ?", CANDIDATE, limit);
        }
        return jdbc.query("SELECT * FROM strategies.trade_candidates WHERE state = ? ORDER BY created_at DESC LIMIT ?",
                CANDIDATE, state.name(), limit);
    }

    public List<TradeCandidate> dueForExpiry(Instant now) {
        return jdbc.query("SELECT * FROM strategies.trade_candidates WHERE state IN ('CREATED', 'RISK_APPROVED') AND expires_at <= ?",
                CANDIDATE, ts(now));
    }

    public List<Map<String, Object>> events(UUID candidateId) {
        return JdbcRows.api(jdbc.queryForList("""
                SELECT seq, from_state, to_state, reason, actor, payload::text AS payload, created_at
                FROM strategies.candidate_events WHERE candidate_id = ? ORDER BY seq
                """, candidateId), json);
    }

    public Map<String, Long> countsByState() {
        Map<String, Long> m = new java.util.LinkedHashMap<>();
        for (CandidateState s : CandidateState.values()) m.put(s.name(), 0L);
        jdbc.query("SELECT state, count(*) FROM strategies.trade_candidates GROUP BY state",
                (RowMapper<Void>) (rs, i) -> { m.put(rs.getString(1), rs.getLong(2)); return null; });
        return m;
    }

    // ── risk decisions ───────────────────────────────────────────────────────

    public UUID insertRiskDecision(UUID candidateId, String purpose, RiskDecision d, Instant now) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO risk.risk_decisions (id, candidate_id, purpose, outcome, symbol, side, volume, risk_amount, risk_percent,
                    reward_risk, account_currency, checks, reasons, parameters, evaluated_at, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?)
                """, id, candidateId, purpose, d.outcome().name(), d.symbol(), d.side() == null ? null : d.side().name(), d.volume(),
                d.riskAmount(), d.riskPercent(), d.rewardRisk(), d.accountCurrency(), toJson(d.checks()), toJson(d.reasons()),
                toJson(d.parameters()), ts(d.evaluatedAt() != null ? d.evaluatedAt() : now), ts(now));
        return id;
    }

    public List<Map<String, Object>> riskDecisions(UUID candidateId, String outcome, int limit) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, candidate_id, purpose, outcome, symbol, side, volume, risk_amount, risk_percent, reward_risk,
                       account_currency, checks::text AS checks, reasons::text AS reasons, evaluated_at, created_at
                FROM risk.risk_decisions WHERE 1 = 1""");
        List<Object> args = new java.util.ArrayList<>();
        if (candidateId != null) { sql.append(" AND candidate_id = ?"); args.add(candidateId); }
        if (outcome != null) { sql.append(" AND outcome = ?"); args.add(outcome); }
        sql.append(" ORDER BY created_at DESC LIMIT ?");
        args.add(limit);
        return JdbcRows.api(jdbc.queryForList(sql.toString(), args.toArray()), json);
    }

    // ── execution audit ──────────────────────────────────────────────────────

    /** Returns false if an execution request with this client order id already exists (idempotency). */
    public boolean insertExecutionRequest(UUID id, UUID candidateId, UUID riskDecisionId, String clientOrderId, String symbol,
                                          TradeIntent.Side side, BigDecimal volume, BigDecimal sl, BigDecimal tp,
                                          Object request, String actor, Instant now) {
        return jdbc.update("""
                INSERT INTO trading.execution_requests (id, candidate_id, risk_decision_id, client_order_id, symbol, side, volume,
                    stop_loss, take_profit, request, requested_by, requested_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)
                ON CONFLICT (client_order_id) DO NOTHING
                """, id, candidateId, riskDecisionId, clientOrderId, symbol, side.name(), volume, sl, tp, toJson(request), actor, ts(now)) == 1;
    }

    public Optional<UUID> executionRequestId(String clientOrderId) {
        return jdbc.query("SELECT id FROM trading.execution_requests WHERE client_order_id = ?",
                (rs, i) -> (UUID) rs.getObject(1), clientOrderId).stream().findFirst();
    }

    public void insertExecutionResponse(UUID requestId, String source, String status, Integer retcode, Object response, Instant now) {
        jdbc.update("""
                INSERT INTO trading.execution_responses (execution_request_id, source, status, retcode, response, received_at)
                VALUES (?, ?, ?, ?, ?::jsonb, ?)
                """, requestId, source, status, retcode, toJson(response), ts(now));
    }

    public List<Map<String, Object>> executions(UUID candidateId) {
        return JdbcRows.api(jdbc.queryForList("""
                SELECT r.id AS request_id, r.client_order_id, r.symbol, r.side, r.volume, r.stop_loss, r.take_profit,
                       r.requested_by, r.requested_at, s.source, s.status, s.retcode, s.response::text AS response, s.received_at
                FROM trading.execution_requests r LEFT JOIN trading.execution_responses s ON s.execution_request_id = r.id
                WHERE r.candidate_id = ? ORDER BY r.requested_at, s.id
                """, candidateId), json);
    }

    // ── mapping ──────────────────────────────────────────────────────────────

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    private static Instant inst(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    private static final RowMapper<TradeCandidate> CANDIDATE = (rs, i) -> new TradeCandidate(
            (UUID) rs.getObject("id"), rs.getString("strategy_id"), rs.getString("strategy_version"),
            rs.getString("strategy_parameters"), rs.getString("symbol"), rs.getString("signal_timeframe"),
            inst(rs, "signal_bar_open_utc"), inst(rs, "signal_bar_close_utc"), rs.getLong("signal_bar_raw"),
            TradeIntent.Side.valueOf(rs.getString("direction")), rs.getBigDecimal("entry_reference"), rs.getBigDecimal("stop_loss"),
            rs.getBigDecimal("take_profit"), rs.getBigDecimal("risk_reward"), rs.getString("strategy_decision"),
            CandidateState.valueOf(rs.getString("state")), inst(rs, "expires_at"), (UUID) rs.getObject("scan_run_id"),
            inst(rs, "created_at"), inst(rs, "updated_at"));
}
