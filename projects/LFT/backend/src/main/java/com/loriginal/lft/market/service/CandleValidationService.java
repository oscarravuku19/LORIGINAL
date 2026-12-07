package com.loriginal.lft.market.service;

import com.loriginal.lft.market.dto.PythonCandleDto;
import com.loriginal.lft.market.entity.Timeframe;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Validates candle data before persistence.
 *
 * <p>Invalid candles are rejected and logged. Missing data is never fabricated.</p>
 *
 * <p>C5 (S4): the future-time check uses the candle's <b>converted UTC</b> open time. The legacy
 * wall-clock label is 2–3 h ahead of UTC, so checking it rejected the most recent real bars.</p>
 */
@Service
public class CandleValidationService {

    private static final Logger log = LoggerFactory.getLogger(CandleValidationService.class);

    /** Tolerance for small clock differences between this PC and the broker. */
    static final long FUTURE_TOLERANCE_SECONDS = 60;

    private final Clock clock;

    public CandleValidationService(Clock clock) {
        this.clock = clock;
    }

    /**
     * Filter and return only valid candles from the supplied list.
     * Invalid entries are logged and discarded.
     */
    public List<BrokerBar> validate(List<BrokerBar> candles, String symbol, String timeframe) {

        try {
            Timeframe.fromLabel(timeframe);
        } catch (IllegalArgumentException e) {
            log.warn("Rejecting candle batch: unknown timeframe '{}' for {}", timeframe, symbol);
            return List.of();
        }

        Instant latestAllowed = clock.instant().plusSeconds(FUTURE_TOLERANCE_SECONDS);
        List<BrokerBar> valid = new ArrayList<>();
        int rejected = 0;

        for (BrokerBar b : candles) {
            String reason = check(b, latestAllowed);
            if (reason == null) {
                valid.add(b);
            } else {
                rejected++;
                log.warn("Rejected candle for {} {} at {} (raw {}): {}",
                        symbol, timeframe, b.time().utc(), b.time().serverWallSeconds(), reason);
            }
        }

        if (rejected > 0) {
            log.warn("Rejected {} of {} candles for {} {}", rejected, candles.size(), symbol, timeframe);
        }
        return valid;
    }

    // ── Internal ──────────────────────────────────────────────────────────────

    private String check(BrokerBar b, Instant latestAllowed) {
        PythonCandleDto c = b.dto();
        if (b.time().utc().isAfter(latestAllowed)) return "UTC open time is in the future";
        if (c.open() == null)       return "open is null";
        if (c.high() == null)       return "high is null";
        if (c.low() == null)        return "low is null";
        if (c.close() == null)      return "close is null";

        if (!positive(c.open()))    return "open must be positive";
        if (!positive(c.high()))    return "high must be positive";
        if (!positive(c.low()))     return "low must be positive";
        if (!positive(c.close()))   return "close must be positive";

        if (c.high().compareTo(c.low()) < 0)   return "high < low";
        if (c.high().compareTo(c.open()) < 0)  return "high < open";
        if (c.high().compareTo(c.close()) < 0) return "high < close";
        if (c.low().compareTo(c.open()) > 0)   return "low > open";
        if (c.low().compareTo(c.close()) > 0)  return "low > close";

        return null; // valid
    }

    private boolean positive(BigDecimal v) {
        return v != null && v.compareTo(BigDecimal.ZERO) > 0;
    }
}
