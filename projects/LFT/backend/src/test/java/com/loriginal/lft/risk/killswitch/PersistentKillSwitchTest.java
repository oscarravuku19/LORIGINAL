package com.loriginal.lft.risk.killswitch;

import com.loriginal.lft.risk.api.KillSwitch;
import com.loriginal.lft.risk.killswitch.PersistentKillSwitch.KillSwitchWriteException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * §13: fail-closed state reading and confirmed writes. A failed or unconfirmed append is never reported as a
 * successful release. Pure unit level with a MOCKED JdbcTemplate (the lft_test integration test covers the table).
 */
class PersistentKillSwitchTest {

    private static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PersistentKillSwitch ks = new PersistentKillSwitch(jdbc, Clock.fixed(NOW, ZoneOffset.UTC));

    private void stateRows(boolean engaged, String reason, String actor) {
        KillSwitch.State row = new KillSwitch.State(engaged, reason, actor, NOW);
        when(jdbc.query(anyString(), any(RowMapper.class))).thenAnswer(inv -> List.of(row));
    }

    private void noStateRows() {
        when(jdbc.query(anyString(), any(RowMapper.class))).thenAnswer(inv -> List.of());
    }

    @Test
    void noRowMeansEngagedByDefault() {
        noStateRows();
        KillSwitch.State s = ks.state();
        assertThat(s.engaged()).isTrue();
        assertThat(s.reason()).contains("No kill switch state recorded");
    }

    @Test
    void unreadableStateMeansEngaged() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenThrow(new RuntimeException("db down"));
        KillSwitch.State s = ks.state();
        assertThat(s.engaged()).isTrue();
        assertThat(s.reason()).contains("unavailable");
    }

    @Test
    void releaseIsConfirmedByTheReadBack() {
        when(jdbc.update(anyString(), any(), any(), any(), any(), any())).thenReturn(1);
        stateRows(false, "operator release", "operator");
        KillSwitch.State s = ks.release("operator release", "operator");
        assertThat(s.engaged()).isFalse();
        assertThat(s.reason()).isEqualTo("operator release");
    }

    @Test
    void engageIsConfirmedByTheReadBack() {
        when(jdbc.update(anyString(), any(), any(), any(), any(), any())).thenReturn(1);
        stateRows(true, "risk", "system");
        assertThat(ks.engage("risk", "system").engaged()).isTrue();
    }

    @Test
    void aFailedInsertIsNeverASuccessfulRelease() {
        when(jdbc.update(anyString(), any(), any(), any(), any(), any()))
                .thenThrow(new RuntimeException("connection lost"));
        assertThatThrownBy(() -> ks.release("operator release", "operator"))
                .isInstanceOf(KillSwitchWriteException.class)
                .hasMessageContaining("was not recorded")
                .hasMessageContaining("ENGAGED");
        stateRows(false, "released earlier", "op");   // even a stale released row: THIS release failed
        assertThatThrownBy(() -> ks.release("operator release", "operator"))
                .isInstanceOf(KillSwitchWriteException.class);
    }

    @Test
    void anInsertReportingOtherThanOneRowIsAnError() {
        when(jdbc.update(anyString(), any(), any(), any(), any(), any())).thenReturn(0);
        assertThatThrownBy(() -> ks.release("operator release", "operator"))
                .isInstanceOf(KillSwitchWriteException.class)
                .hasMessageContaining("0 rows instead of 1");
        when(jdbc.update(anyString(), any(), any(), any(), any(), any())).thenReturn(2);
        assertThatThrownBy(() -> ks.engage("risk", "op"))
                .isInstanceOf(KillSwitchWriteException.class)
                .hasMessageContaining("2 rows instead of 1");
    }

    @Test
    void aReleaseThatReadsBackEngagedIsNotASuccess() {
        when(jdbc.update(anyString(), any(), any(), any(), any(), any())).thenReturn(1);
        // the read-back still reports engaged: a concurrent ENGAGE won the race
        stateRows(true, "concurrent engage", "risk");
        assertThatThrownBy(() -> ks.release("operator release", "operator"))
                .isInstanceOf(KillSwitchWriteException.class)
                .hasMessageContaining("read-back").hasMessageContaining("ENGAGED");
    }

    @Test
    void blankReasonAndOversizedInputAreRejected() {
        assertThatThrownBy(() -> ks.release(" ", "op")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ks.engage("x".repeat(501), "op")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ks.engage("reason", "a".repeat(65))).isInstanceOf(IllegalArgumentException.class);
    }
}
