package com.loriginal.lft.strategies.lifecycle;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** Lifecycle of a trade candidate, from strategy signal to final outcome. Transitions are explicit and audited. */
public enum CandidateState {
    CREATED, RISK_APPROVED, RISK_REJECTED, EXECUTION_PENDING, EXECUTED, EXPIRED, FAILED, CANCELLED;

    private static final Map<CandidateState, Set<CandidateState>> ALLOWED = Map.of(
            CREATED, EnumSet.of(RISK_APPROVED, RISK_REJECTED, EXPIRED, CANCELLED),
            RISK_APPROVED, EnumSet.of(EXECUTION_PENDING, EXPIRED, CANCELLED),
            EXECUTION_PENDING, EnumSet.of(EXECUTED, FAILED),
            RISK_REJECTED, EnumSet.noneOf(CandidateState.class),
            EXECUTED, EnumSet.noneOf(CandidateState.class),
            EXPIRED, EnumSet.noneOf(CandidateState.class),
            FAILED, EnumSet.noneOf(CandidateState.class),
            CANCELLED, EnumSet.noneOf(CandidateState.class));

    public boolean canMoveTo(CandidateState next) {
        return ALLOWED.get(this).contains(next);
    }

    public boolean terminal() {
        return ALLOWED.get(this).isEmpty();
    }
}
