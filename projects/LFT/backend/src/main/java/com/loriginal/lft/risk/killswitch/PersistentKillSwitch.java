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

    /** Advisory lock key serialising kill-switch writes, so id order equals commit order. */
    static final long WRITE_LOCK_KEY = 0x4C46544B53L; // "LFTKS"

    /**
     * Append one event and confirm the resulting state by reading it back.
     *
     * <p>The INSERT takes a transaction-scoped advisory lock first, so concurrent engage/release writes are serialised
     * and the row with the highest id is always the last one committed. A failed or unconfirmed write is never
     * reported as success: an INSERT that does not report exactly one row throws, and a release whose read-back is
     * not "released" throws {@link KillSwitchWriteException} (the switch then stays, or reads as, ENGAGED).</p>
     */
    private State append(boolean engaged, String reason, String actor) {
        if (reason == null || reason.isBlank()) throw new IllegalArgumentException("A reason is required.");
        String who = actor == null || actor.isBlank() ? "unknown" : actor.trim();
        if (reason.trim().length() > 500) throw new IllegalArgumentException("Reason must be at most 500 characters.");
        if (who.length() > 64) throw new IllegalArgumentException("Actor must be at most 64 characters.");
        Instant now = clock.instant();
        int rows;
        try {
            rows = jdbc.update("""
                    WITH lock AS (SELECT pg_advisory_xact_lock(?))
                    INSERT INTO risk.kill_switch_events (engaged, reason, actor, created_at)
                    SELECT ?, ?, ?, ? FROM lock
                    """, WRITE_LOCK_KEY, engaged, reason.trim(), who, Timestamp.from(now));
        } catch (RuntimeException e) {
            log.error("Kill switch {} by {} FAILED to persist: {}", engaged ? "ENGAGE" : "RELEASE", who, e.getMessage());
            throw new KillSwitchWriteException("Kill switch " + (engaged ? "engage" : "release") + " was not recorded: "
                    + e.getMessage() + (engaged ? " (state reads as ENGAGED while the database is unavailable)"
                    : " (release was not confirmed; state must be treated as ENGAGED)"), e);
        }
        if (rows != 1) {
            throw new KillSwitchWriteException("Kill switch " + (engaged ? "engage" : "release") + " insert reported " + rows
                    + " rows instead of 1; state not changed by this request.", null);
        }
        State after = state();
        if (after.engaged() != engaged) {
            throw new KillSwitchWriteException("Kill switch " + (engaged ? "engage" : "release") + " was written but the read-back"
                    + " state is " + (after.engaged() ? "ENGAGED" : "RELEASED") + " (" + after.reason() + ").", null);
        }
        log.warn("Kill switch {} by {}: {}", engaged ? "ENGAGED" : "RELEASED", who, reason);
        return after;
    }

    /** A kill-switch write that did not take effect. Never treat as success. */
    public static class KillSwitchWriteException extends RuntimeException {
        public KillSwitchWriteException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
