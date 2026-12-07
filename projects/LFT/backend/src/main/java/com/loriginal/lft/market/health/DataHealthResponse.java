package com.loriginal.lft.market.health;

import com.loriginal.lft.market.tick.TickResponse;

import java.time.Instant;
import java.util.List;

/** Result of {@code GET /api/v1/market/data-health}. */
public record DataHealthResponse(
        HealthStatus status,
        Instant generatedAt,
        String brokerTimeRule,
        List<SymbolHealth> symbols
) {

    /** Health of one symbol: tick plus the latest completed H1 and H4 bars. */
    public record SymbolHealth(
            String symbol,
            HealthStatus status,
            TickResponse tick,
            BarHealth h1,
            BarHealth h4
    ) {
    }

    /**
     * Latest completed bar of one timeframe.
     *
     * @param latestBarOpenUtc  UTC open of the latest completed bar (null when none could be validated)
     * @param latestBarCloseUtc UTC close of that bar
     * @param serverTimeRaw     raw broker wall-clock seconds of that bar
     * @param ageSeconds        now minus the bar's close time
     * @param barsReturned      bars delivered by Python (including the forming bar)
     */
    public record BarHealth(
            String timeframe,
            HealthStatus status,
            Instant latestBarOpenUtc,
            Instant latestBarCloseUtc,
            Long serverTimeRaw,
            Long ageSeconds,
            int barsReturned,
            String reason
    ) {
    }
}
