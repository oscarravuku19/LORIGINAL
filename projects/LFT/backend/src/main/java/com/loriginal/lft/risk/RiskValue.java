package com.loriginal.lft.risk;

import java.math.BigDecimal;

/**
 * A money input of the risk engine with an explicit state, so that "unknown" can never be mistaken for zero.
 *
 * <ul>
 *   <li>CALCULATED: a computed, usable amount;</li>
 *   <li>ZERO: known to be exactly zero (for example no open positions);</li>
 *   <li>UNKNOWN: could not be computed from the data we have (for example the new trade was not sized);</li>
 *   <li>UNAVAILABLE: the source did not provide it (broker field missing);</li>
 *   <li>INVALID: provided but unusable (negative balance, non-positive equity, ...).</li>
 * </ul>
 * Only CALCULATED and ZERO values may be used in arithmetic; every check that needs another state fails closed.
 */
public record RiskValue(State state, BigDecimal amount, String note) {

    public enum State { CALCULATED, ZERO, UNKNOWN, UNAVAILABLE, INVALID }

    public RiskValue {
        if ((state == State.CALCULATED || state == State.ZERO) && amount == null) {
            throw new IllegalArgumentException(state + " requires an amount");
        }
        if (state != State.CALCULATED && state != State.ZERO) {
            amount = null;
        }
    }

    public static RiskValue of(BigDecimal amount) {
        if (amount == null) {
            return new RiskValue(State.UNAVAILABLE, null, "no value");
        }
        return amount.signum() == 0 ? new RiskValue(State.ZERO, BigDecimal.ZERO, null) : new RiskValue(State.CALCULATED, amount, null);
    }

    public static RiskValue unknown(String note) {
        return new RiskValue(State.UNKNOWN, null, note);
    }

    public static RiskValue unavailable(String note) {
        return new RiskValue(State.UNAVAILABLE, null, note);
    }

    public static RiskValue invalid(String note) {
        return new RiskValue(State.INVALID, null, note);
    }

    public boolean usable() {
        return state == State.CALCULATED || state == State.ZERO;
    }

    @Override
    public String toString() {
        return usable() ? RiskMath.fmt(amount) : state + (note == null ? "" : " (" + note + ")");
    }
}
