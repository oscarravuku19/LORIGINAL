package com.loriginal.lft.market.time;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.time.zone.ZoneRulesProvider;
import java.util.List;
import java.util.Objects;

/**
 * Converts MT5 broker server wall-clock timestamps to true UTC instants and back.
 *
 * <h2>Background (Phase 0)</h2>
 * <p>MT5 bar and tick times are the broker server's wall clock encoded as "seconds since 1970"
 * as if that wall clock were UTC. For MetaQuotes-Demo the server clock follows EET/EEST
 * (UTC+2 in winter, UTC+3 from the last Sunday of March to the last Sunday of October),
 * modelled with the IANA zone {@code Europe/Athens}.</p>
 *
 * <h2>Evidence and limitations</h2>
 * <ul>
 *   <li>Winter offset UTC+2: verified live (2026-12-06 MQL5 D=7200 ×3; 2026-12-07 tick residuals,
 *       271 EURUSD ticks within −528..−110 ms of the +7200 s rule).</li>
 *   <li>Summer offset UTC+3 and the EU switch dates: inferred from historical rollover/volume
 *       evidence (2022–2026) under the approved documentation waiver. <b>Not verified live.</b>
 *       The first live checks are 2027-03-14..03-28 (US DST, EU standard: server must stay +2)
 *       and after 2027-03-28 (server must be +3).</li>
 *   <li>The rule is provisional and versioned ({@link #ruleId()}); a broker or EU policy change
 *       requires a new rule id, never a silent edit.</li>
 * </ul>
 *
 * <h2>Contract</h2>
 * <ul>
 *   <li>Server → UTC is strict: wall-clock times inside a DST gap (non-existent) or overlap
 *       (ambiguous) are rejected with {@link BrokerTimeException}. Both occur only on Sundays
 *       03:00–04:00 server time, when FX is closed, so a real bar there is a data anomaly.</li>
 *   <li>UTC → server is total (every instant has exactly one wall-clock reading).</li>
 *   <li>The raw value is always kept next to the converted instant ({@link BrokerTimestamp}).</li>
 * </ul>
 *
 * <p>S4 wires this class into ingestion, backfill and API time filters through
 * {@link BrokerTimeConfig}. It is thread-safe and immutable.</p>
 */
public final class BrokerTimeConverter {

    /** Rule id for MetaQuotes-Demo: EET/EEST via Europe/Athens, EU switch dates. */
    public static final String RULE_MQDEMO_EET_EU_V1 = "MQDEMO-EET-EU-v1";
    /** Exness MT5 servers documented and observed to use UTC+0 year-round. */
    public static final String RULE_EXNESS_UTC0_V1 = "EXNESS-UTC0-v1";

    private final String ruleId;
    private final ZoneId zone;
    private final ZoneRules rules;

    public BrokerTimeConverter(String ruleId, ZoneId zone) {
        this.ruleId = Objects.requireNonNull(ruleId, "ruleId");
        this.zone = Objects.requireNonNull(zone, "zone");
        this.rules = zone.getRules();
    }

    /** Provisional converter for the MetaQuotes-Demo server. */
    public static BrokerTimeConverter metaQuotesDemo() {
        return new BrokerTimeConverter(RULE_MQDEMO_EET_EU_V1, ZoneId.of("Europe/Athens"));
    }

    /** Fixed UTC converter for the Exness MT5 server. */
    public static BrokerTimeConverter exnessUtc() {
        return new BrokerTimeConverter(RULE_EXNESS_UTC0_V1, ZoneOffset.UTC);
    }

    /**
     * Resolve only explicitly supported MT5 server identities. Unknown servers must never
     * silently inherit another broker's timezone rule.
     */
    public static BrokerTimeConverter forServer(String server) {
        if (server == null || server.isBlank()) {
            throw new IllegalStateException("MT5 server identity is missing; refusing candle timestamp conversion.");
        }
        String identity = server.strip();
        if ("Exness-MT5Trial10".equalsIgnoreCase(identity)) {
            return exnessUtc();
        }
        if ("MetaQuotes-Demo".equalsIgnoreCase(identity)) {
            return metaQuotesDemo();
        }
        throw new IllegalStateException("No verified broker time rule for MT5 server '" + identity + "'.");
    }

    public String ruleId() {
        return ruleId;
    }

    public ZoneId zone() {
        return zone;
    }

    /** IANA tz database version used by this JVM for the zone (record it with converted data). */
    public String tzdbVersion() {
        return rules.isFixedOffset() ? "fixed" : ZoneRulesProvider.getVersions(zone.getId()).lastKey();
    }

    // ── Server wall clock → UTC ──────────────────────────────────────────────

    /**
     * Convert MT5 seconds (bar {@code time}, tick {@code time}) to a UTC instant.
     *
     * @throws BrokerTimeException if the wall-clock time falls in a DST gap or overlap
     */
    public Instant toUtc(long serverWallSeconds) {
        LocalDateTime wall = LocalDateTime.ofEpochSecond(serverWallSeconds, 0, ZoneOffset.UTC);
        return wall.toInstant(strictOffset(wall, serverWallSeconds));
    }

    /**
     * Convert MT5 milliseconds (tick {@code time_msc}) to a UTC instant, keeping millisecond precision.
     *
     * @throws BrokerTimeException if the wall-clock time falls in a DST gap or overlap
     */
    public Instant toUtcMillis(long serverWallMillis) {
        long seconds = Math.floorDiv(serverWallMillis, 1000L);
        int millis = (int) Math.floorMod(serverWallMillis, 1000L);
        return toUtc(seconds).plusMillis(millis);
    }

    /** Convert and keep the raw value, applied offset and rule id together. */
    public BrokerTimestamp convert(long serverWallSeconds) {
        Instant utc = toUtc(serverWallSeconds);
        return new BrokerTimestamp(serverWallSeconds, utc, rules.getOffset(utc).getTotalSeconds(), ruleId);
    }

    // ── UTC → server wall clock (request boundaries) ─────────────────────────

    /** UTC instant → MT5 server wall-clock seconds, e.g. for copy_rates_range boundaries. */
    public long toServerWallSeconds(Instant utc) {
        Objects.requireNonNull(utc, "utc");
        return utc.getEpochSecond() + rules.getOffset(utc).getTotalSeconds();
    }

    /** Server offset from UTC in effect at {@code utc}, in seconds (7200 winter, 10800 summer). */
    public int offsetSecondsAt(Instant utc) {
        return rules.getOffset(Objects.requireNonNull(utc, "utc")).getTotalSeconds();
    }

    // ── internals ────────────────────────────────────────────────────────────

    private ZoneOffset strictOffset(LocalDateTime wall, long raw) {
        List<ZoneOffset> valid = rules.getValidOffsets(wall);
        if (valid.size() == 1) {
            return valid.get(0);
        }
        ZoneOffsetTransition tr = rules.getTransition(wall);
        if (valid.isEmpty()) {
            throw new BrokerTimeException(BrokerTimeException.Kind.GAP, raw, wall, tr, ruleId);
        }
        throw new BrokerTimeException(BrokerTimeException.Kind.OVERLAP, raw, wall, tr, ruleId);
    }

    /** Raw MT5 server time preserved next to its UTC conversion. */
    public record BrokerTimestamp(long serverWallSeconds, Instant utc, int offsetSeconds, String ruleId) {
    }

    /** A wall-clock time that does not map to exactly one instant. Never guessed. */
    public static final class BrokerTimeException extends DateTimeException {
        public enum Kind { GAP, OVERLAP }

        private final Kind kind;
        private final long serverWallSeconds;

        BrokerTimeException(Kind kind, long raw, LocalDateTime wall, ZoneOffsetTransition tr, String ruleId) {
            super(kind + ": broker server time " + wall + " (raw " + raw + ") is "
                    + (kind == Kind.GAP ? "skipped" : "ambiguous") + " under " + ruleId
                    + (tr != null ? " (transition at " + tr.getInstant() + ")" : ""));
            this.kind = kind;
            this.serverWallSeconds = raw;
        }

        public Kind kind() {
            return kind;
        }

        public long serverWallSeconds() {
            return serverWallSeconds;
        }
    }
}
