package com.loriginal.lft.market.service;

import com.loriginal.lft.market.dto.PythonCandleDto;
import com.loriginal.lft.market.entity.Timeframe;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Validates candle data before persistence.
 *
 * <p>Invalid candles are rejected and logged. Missing data is never fabricated.</p>
 */
@Service
public class CandleValidationService {

    private static final Logger log = LoggerFactory.getLogger(CandleValidationService.class);

    /**
     * Filter and return only valid candles from the supplied list.
     * Invalid entries are logged and discarded.
     *
     * @param candles    raw candles from the Python service
     * @param symbol     symbol name for logging context
     * @param timeframe  timeframe label for logging context
     */
    public List<PythonCandleDto> validate(
            List<PythonCandleDto> candles, String symbol, String timeframe) {

        // Validate timeframe label
        try {
            Timeframe.fromLabel(timeframe);
        } catch (IllegalArgumentException e) {
            log.warn("Rejecting candle batch: unknown timeframe '{}' for {}", timeframe, symbol);
            return List.of();
        }

        List<PythonCandleDto> valid = new ArrayList<>();
        int rejected = 0;

        for (PythonCandleDto c : candles) {
            String reason = check(c);
            if (reason == null) {
                valid.add(c);
            } else {
                rejected++;
                log.warn("Rejected candle for {} {} at {}: {}",
                        symbol, timeframe, c.openTime(), reason);
            }
        }

        if (rejected > 0) {
            log.warn("Rejected {} of {} candles for {} {}",
                    rejected, candles.size(), symbol, timeframe);
        }

        return valid;
    }

    // ── Internal ──────────────────────────────────────────────────────────────

    private String check(PythonCandleDto c) {
        if (c.openTime() == null)   return "openTime is null";
        if (c.openTime().isAfter(Instant.now().plusSeconds(60)))
                                    return "openTime is in the future";
        if (c.open() == null)       return "open is null";
        if (c.high() == null)       return "high is null";
        if (c.low() == null)        return "low is null";
        if (c.close() == null)      return "close is null";

        if (!positive(c.open()))    return "open must be positive";
        if (!positive(c.high()))    return "high must be positive";
        if (!positive(c.low()))     return "low must be positive";
        if (!positive(c.close()))   return "close must be positive";

        if (c.high().compareTo(c.low()) < 0)
                                    return "high < low";
        if (c.high().compareTo(c.open()) < 0)
                                    return "high < open";
        if (c.high().compareTo(c.close()) < 0)
                                    return "high < close";
        if (c.low().compareTo(c.open()) > 0)
                                    return "low > open";
        if (c.low().compareTo(c.close()) > 0)
                                    return "low > close";

        return null; // valid
    }

    private boolean positive(BigDecimal v) {
        return v != null && v.compareTo(BigDecimal.ZERO) > 0;
    }
}
