package com.loriginal.lft.market.health;

/**
 * Data health verdict, ordered from best to worst. The overall status of a group is its worst member.
 * INVALID (contract violation) is worse than UNAVAILABLE (no data), which is worse than STALE (old data).
 */
public enum HealthStatus {
    FRESH, STALE, UNAVAILABLE, INVALID;

    public static HealthStatus worst(HealthStatus a, HealthStatus b) {
        return a.compareTo(b) >= 0 ? a : b;
    }
}
