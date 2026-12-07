package com.loriginal.lft.risk.killswitch;

import com.loriginal.lft.risk.api.KillSwitch;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Central kill switch persisted as an append-only event log ({@code risk.kill_switch_events}, V10).
 *
 * <p>Fail-safe: if there is no row, or the state cannot be read (table missing, database error), the switch
 * reports ENGAGED, so the risk gateway rejects and execution refuses.</p>
 */
@Component
public class PersistentKillSwitch implements KillSwitch {

    private static final Logger log = LoggerFactory.getLogger(PersistentKillSwitch.class);

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public PersistentKillSwitch(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public State state() {
        try {
            List<State> rows = jdbc.query(
                    "SELECT engaged, reason, actor, created_at FROM risk.kill_switch_events ORDER BY id DESC LIMIT 1",
                    (rs, i) -> new State(rs.getBoolean(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant()));
            if (rows.isEmpty()) {
                return new State(true, "No kill switch state recorded: engaged by default.", "system", clock.instant());
            }
            return rows.getFirst();
        } catch (RuntimeException e) {
            log.warn("Kill switch state unavailable ({}); reporting ENGAGED", e.getMessage());
            return new State(true, "Kill switch state unavailable: " + e.getMessage(), "system", clock.instant());
        }
    }

    @Override
    public State engage(String reason, String actor) {
        return append(true, reason, actor);
    }

    @Override
    public State release(String reason, String actor) {
        return append(false, reason, actor);
    }

    private State append(boolean engaged, String reason, String actor) {
        if (reason == null || reason.isBlank()) throw new IllegalArgumentException("A reason is required.");
        String who = actor == null || actor.isBlank() ? "unknown" : actor;
        Instant now = clock.instant();
        jdbc.update("INSERT INTO risk.kill_switch_events (engaged, reason, actor, created_at) VALUES (?, ?, ?, ?)",
                engaged, reason.trim(), who, Timestamp.from(now));
        log.warn("Kill switch {} by {}: {}", engaged ? "ENGAGED" : "RELEASED", who, reason);
        return state();
    }
}
