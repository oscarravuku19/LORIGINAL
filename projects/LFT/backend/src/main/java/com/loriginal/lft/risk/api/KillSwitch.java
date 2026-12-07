package com.loriginal.lft.risk.api;

import java.time.Instant;

/**
 * Central emergency stop (shared contract). Engaged = the risk gateway rejects everything and the execution
 * service refuses to send. Implemented by the integration owner (persisted in lft_test, ENGAGED on unknown state).
 */
public interface KillSwitch {

    State state();

    State engage(String reason, String actor);

    State release(String reason, String actor);

    record State(boolean engaged, String reason, String actor, Instant changedAt) {
    }
}
