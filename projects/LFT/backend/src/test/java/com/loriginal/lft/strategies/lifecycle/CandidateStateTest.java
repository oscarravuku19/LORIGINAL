package com.loriginal.lft.strategies.lifecycle;

import org.junit.jupiter.api.Test;

import static com.loriginal.lft.strategies.lifecycle.CandidateState.*;
import static org.assertj.core.api.Assertions.assertThat;

class CandidateStateTest {

    @Test
    void onlyDocumentedTransitionsAreAllowed() {
        assertThat(CREATED.canMoveTo(RISK_APPROVED)).isTrue();
        assertThat(CREATED.canMoveTo(RISK_REJECTED)).isTrue();
        assertThat(CREATED.canMoveTo(EXECUTION_PENDING)).isFalse(); // cannot bypass risk
        assertThat(RISK_REJECTED.canMoveTo(EXECUTION_PENDING)).isFalse();
        assertThat(RISK_APPROVED.canMoveTo(EXECUTION_PENDING)).isTrue();
        assertThat(EXECUTION_PENDING.canMoveTo(EXECUTED)).isTrue();
        assertThat(EXECUTION_PENDING.canMoveTo(CANCELLED)).isFalse(); // an order may exist: no silent cancel
        assertThat(EXECUTION_PENDING.canMoveTo(EXPIRED)).isFalse();
        for (CandidateState t : new CandidateState[]{RISK_REJECTED, EXECUTED, EXPIRED, FAILED, CANCELLED}) {
            assertThat(t.terminal()).isTrue();
        }
    }
}
