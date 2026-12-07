package com.loriginal.lft.market.tick;

import com.loriginal.lft.market.dto.PythonTickDto;
import com.loriginal.lft.market.time.BrokerTimeConverter;
import com.loriginal.lft.market.time.BrokerTimeConverter.BrokerTimeException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Classifies the latest tick of a symbol. Read-only; nothing is stored.
 *
 * <ul>
 *   <li>UNAVAILABLE: the Python service could not deliver a tick.</li>
 *   <li>INVALID: contract violation or implausible data: missing raw time, unexpected time basis,
 *       {@code time_msc} disagreeing with the raw second, raw time before year 2000 (e.g. 1970),
 *       DST gap/overlap refusal, time in the future, bid/ask missing, non-positive or crossed.</li>
 *   <li>STALE: valid, but older than {@code lft.market.tick.max-age-seconds} (default 120 s).
 *       Expected whenever the FX market is closed.</li>
 *   <li>FRESH: valid and within the maximum age.</li>
 * </ul>
 */
@Service
public class TickService {

    /** 2000-01-01T00:00:00Z as raw seconds: any earlier broker time is a placeholder, not a quote. */
    static final long MIN_PLAUSIBLE_RAW = 946_684_800L;

    private final TickClient client;
    private final BrokerTimeConverter converter;
    private final Clock clock;
    private final Duration maxAge;
    private final Duration futureTolerance;

    public TickService(TickClient client, BrokerTimeConverter converter, Clock clock,
                       @Value("${lft.market.tick.max-age-seconds:120}") long maxAgeSeconds,
                       @Value("${lft.market.tick.future-tolerance-seconds:10}") long futureToleranceSeconds) {
        if (maxAgeSeconds < 1 || futureToleranceSeconds < 0) {
            throw new IllegalArgumentException("lft.market.tick: invalid settings");
        }
        this.client = client;
        this.converter = converter;
        this.clock = clock;
        this.maxAge = Duration.ofSeconds(maxAgeSeconds);
        this.futureTolerance = Duration.ofSeconds(futureToleranceSeconds);
    }

    /** @throws IllegalArgumentException for a symbol that is not a plausible broker symbol */
    public TickResponse tick(String symbol) {
        PythonTickDto t;
        try {
            t = client.fetch(symbol);
        } catch (TickUnavailableException e) {
            return TickResponse.unavailable(symbol, e.getMessage());
        }
        Instant now = clock.instant();
        return classify(symbol, t, now);
    }

    TickResponse classify(String symbol, PythonTickDto t, Instant now) {
        BigDecimal bid = t.bid(), ask = t.ask();
        String problem = null;
        Instant utc = null;

        if (t.serverTimeRaw() == null) {
            problem = "tick has no server_time_raw (Python service not on the S2 contract)";
        } else if (t.serverTimeRaw() < MIN_PLAUSIBLE_RAW) {
            problem = "implausible tick time (raw " + t.serverTimeRaw() + " is before 2000-01-01): no quote has been received";
        } else {
            try {
                utc = t.utcTime(converter);
            } catch (BrokerTimeException e) {
                problem = "DST conversion refused: " + e.getMessage();
            } catch (IllegalStateException e) {
                problem = e.getMessage();
            }
        }
        if (problem == null) {
            if (utc.isAfter(now.plus(futureTolerance))) {
                problem = "tick time " + utc + " is in the future (now " + now + ")";
            } else if (bid == null || ask == null) {
                problem = "tick without bid/ask";
            } else if (bid.signum() <= 0 || ask.signum() <= 0) {
                problem = "non-positive bid/ask (" + bid + "/" + ask + ")";
            } else if (ask.compareTo(bid) < 0) {
                problem = "crossed quote: ask " + ask + " < bid " + bid;
            }
        }
        Long ageMs = utc != null ? Duration.between(utc, now).toMillis() : null;
        if (problem != null) {
            return build(symbol, t, utc, ageMs, TickStatus.INVALID, problem);
        }
        if (ageMs > maxAge.toMillis()) {
            return build(symbol, t, utc, ageMs, TickStatus.STALE,
                    "latest tick is " + (ageMs / 1000) + " s old (max " + maxAge.toSeconds() + " s): market closed or feed stopped");
        }
        return build(symbol, t, utc, ageMs, TickStatus.FRESH, null);
    }

    private static TickResponse build(String symbol, PythonTickDto t, Instant utc, Long ageMs, TickStatus status, String reason) {
        return new TickResponse(symbol, t.bid(), t.ask(), t.spreadPoints(), t.digits(), utc,
                t.serverTimeRaw(), t.timeMsc(), ageMs, status, reason);
    }
}
