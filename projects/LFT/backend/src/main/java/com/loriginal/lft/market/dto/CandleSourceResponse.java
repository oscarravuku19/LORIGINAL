package com.loriginal.lft.market.dto;

import java.time.Instant;
import java.util.UUID;

/** One broker-specific candle series stored for an instrument and timeframe. */
public record CandleSourceResponse(
        UUID brokerInstrumentId,
        String brokerName,
        String brokerSymbol,
        boolean active,
        long candleCount,
        Instant latestCandleTime
) {}
