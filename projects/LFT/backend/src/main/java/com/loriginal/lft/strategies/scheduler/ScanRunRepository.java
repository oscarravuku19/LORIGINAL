package com.loriginal.lft.strategies.scheduler;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** {@code strategies.scan_runs} (V10, test environment). */
@Repository
public class ScanRunRepository {

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public ScanRunRepository(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void start(UUID id, String strategyId, String trigger, List<String> symbols, Instant at) {
        jdbc.update("INSERT INTO strategies.scan_runs (id, strategy_id, trigger_type, status, started_at, symbols) VALUES (?, ?, ?, 'RUNNING', ?, ?::jsonb)",
                id, strategyId, trigger, Timestamp.from(at), json.writeValueAsString(symbols));
    }

    public void finish(UUID id, String status, Instant at, long durationMs, Map<String, Long> counts, int created,
                       int duplicates, int expired, String message) {
        jdbc.update("""
                UPDATE strategies.scan_runs SET status = ?, completed_at = ?, duration_ms = ?, status_counts = ?::jsonb,
                       candidates_created = ?, duplicates_skipped = ?, expired = ?, message = ? WHERE id = ?
                """, status, Timestamp.from(at), durationMs, json.writeValueAsString(counts == null ? Map.of() : counts),
                created, duplicates, expired, message, id);
    }

    public void skipped(UUID id, String strategyId, String trigger, Instant at, String message) {
        jdbc.update("""
                INSERT INTO strategies.scan_runs (id, strategy_id, trigger_type, status, started_at, completed_at, duration_ms, message)
                VALUES (?, ?, ?, 'SKIPPED', ?, ?, 0, ?)
                """, id, strategyId, trigger, Timestamp.from(at), Timestamp.from(at), message);
    }

    public List<Map<String, Object>> recent(int limit) {
        return com.loriginal.lft.strategies.lifecycle.JdbcRows.api(jdbc.queryForList("""
                SELECT id, strategy_id, trigger_type, status, started_at, completed_at, duration_ms, symbols::text AS symbols,
                       status_counts::text AS status_counts, candidates_created, duplicates_skipped, expired, message
                FROM strategies.scan_runs ORDER BY started_at DESC LIMIT ?
                """, limit), json);
    }

    public List<Map<String, Object>> lastSuccessful() {
        return jdbc.queryForList("SELECT id, started_at, completed_at, duration_ms FROM strategies.scan_runs WHERE status = 'COMPLETED' ORDER BY started_at DESC LIMIT 1");
    }
}
