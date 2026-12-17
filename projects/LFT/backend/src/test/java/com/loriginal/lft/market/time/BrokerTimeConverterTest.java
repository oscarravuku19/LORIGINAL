package com.loriginal.lft.market.time;

import com.loriginal.lft.market.time.BrokerTimeConverter.BrokerTimeException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Standalone unit tests; no Spring context, no database. */
class BrokerTimeConverterTest {

    private final BrokerTimeConverter c = BrokerTimeConverter.metaQuotesDemo();

    private static long wall(String isoLocal) {
        return LocalDateTime.parse(isoLocal).toEpochSecond(ZoneOffset.UTC);
    }

    @Test
    void exnessServerUsesDedicatedUtcRuleWithoutChangingMetaQuotesRule() {
        BrokerTimeConverter exness = BrokerTimeConverter.forServer("Exness-MT5Trial10");
        long raw = wall("2026-12-09T20:22:19");
        var converted = exness.convert(raw);

        assertThat(exness.ruleId()).isEqualTo(BrokerTimeConverter.RULE_EXNESS_UTC0_V1);
        assertThat(converted.serverWallSeconds()).isEqualTo(raw);
        assertThat(converted.utc()).isEqualTo(Instant.parse("2026-12-09T20:22:19Z"));
        assertThat(converted.offsetSeconds()).isZero();
        assertThat(exness.toServerWallSeconds(Instant.parse("2026-12-09T20:22:19Z"))).isEqualTo(raw);
        assertThat(exness.tzdbVersion()).isEqualTo("fixed");
        assertThat(BrokerTimeConverter.metaQuotesDemo().ruleId())
                .isEqualTo(BrokerTimeConverter.RULE_MQDEMO_EET_EU_V1);
    }

    @Test
    void serverResolutionIsCaseInsensitiveButRejectsUnknownServers() {
        assertThat(BrokerTimeConverter.forServer("exness-mt5trial10").ruleId())
                .isEqualTo(BrokerTimeConverter.RULE_EXNESS_UTC0_V1);
        assertThat(BrokerTimeConverter.forServer("MetaQuotes-Demo").ruleId())
                .isEqualTo(BrokerTimeConverter.RULE_MQDEMO_EET_EU_V1);
        assertThatThrownBy(() -> BrokerTimeConverter.forServer("Unverified-Broker"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No verified broker time rule");
        assertThatThrownBy(() -> BrokerTimeConverter.forServer(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("identity is missing");
    }

    // Phase 0 agreed vectors (server wall clock -> UTC).
    @ParameterizedTest
    @CsvSource({
            "2026-03-27T22:55, 2026-03-27T20:55:00Z",  // last bar before EU spring change, US already DST: +2
            "2026-03-30T00:00, 2026-03-29T21:00:00Z",  // first bar after EU spring change: +3
            "2026-10-23T23:55, 2026-10-23T20:55:00Z",  // summer: +3
            "2026-10-26T00:00, 2026-10-25T22:00:00Z",  // after EU autumn change: +2
            "2026-12-04T23:59, 2026-12-04T21:59:00Z",  // raw 1796428740, winter: +2
    })
    void agreedVectors(String serverWall, String utc) {
        assertThat(c.toUtc(wall(serverWall))).isEqualTo(Instant.parse(utc));
    }

    @Test
    void liveWinterOffsetObserved20261207() {
        // First live EURUSD tick of Test A (2026-12-07): time_msc 1796634225499 server wall clock.
        Instant utc = c.toUtcMillis(1_796_634_225_499L);
        assertThat(utc).isEqualTo(Instant.parse("2026-12-07T07:03:45.499Z"));
        assertThat(c.offsetSecondsAt(utc)).isEqualTo(7200);
    }

    @Test
    void preservesRawValueNextToUtc() {
        var t = c.convert(1_796_428_740L);
        assertThat(t.serverWallSeconds()).isEqualTo(1_796_428_740L);
        assertThat(t.utc()).isEqualTo(Instant.parse("2026-12-04T21:59:00Z"));
        assertThat(t.offsetSeconds()).isEqualTo(7200);
        assertThat(t.ruleId()).isEqualTo("MQDEMO-EET-EU-v1");
    }

    @ParameterizedTest
    @CsvSource({"2022-03-27", "2023-03-26", "2024-03-31", "2025-03-30", "2026-03-29", "2027-03-28"})
    void springGapIsRejected(String sunday) {
        assertThatThrownBy(() -> c.toUtc(wall(sunday + "T03:30")))
                .isInstanceOf(BrokerTimeException.class)
                .satisfies(e -> assertThat(((BrokerTimeException) e).kind()).isEqualTo(BrokerTimeException.Kind.GAP));
        // Edges resolve unambiguously.
        assertThat(c.toUtc(wall(sunday + "T02:59:59"))).isEqualTo(Instant.parse(sunday + "T00:59:59Z"));
        assertThat(c.toUtc(wall(sunday + "T04:00"))).isEqualTo(Instant.parse(sunday + "T01:00:00Z"));
    }

    @ParameterizedTest
    @CsvSource({"2022-10-30", "2023-10-29", "2024-10-27", "2025-10-26", "2026-10-25", "2027-10-31"})
    void autumnOverlapIsRejected(String sunday) {
        assertThatThrownBy(() -> c.toUtc(wall(sunday + "T03:30")))
                .isInstanceOf(BrokerTimeException.class)
                .satisfies(e -> assertThat(((BrokerTimeException) e).kind()).isEqualTo(BrokerTimeException.Kind.OVERLAP));
        assertThat(c.toUtc(wall(sunday + "T04:00"))).isEqualTo(Instant.parse(sunday + "T02:00:00Z"));
    }

    @Test
    void utcToServerIsInverseOutsideTransitions() {
        for (String s : List.of("2026-01-15T10:00:00Z", "2026-07-15T10:00:00Z", "2026-03-20T10:00:00Z", "2026-12-07T07:00:00Z")) {
            Instant utc = Instant.parse(s);
            assertThat(c.toUtc(c.toServerWallSeconds(utc))).isEqualTo(utc);
        }
        // Request boundary example: 2026-12-04 21:00Z is MT5 raw 23:00 server time.
        assertThat(c.toServerWallSeconds(Instant.parse("2026-12-04T21:00:00Z"))).isEqualTo(1_796_425_200L);
    }

    @Test
    void reportsTzdbVersion() {
        assertThat(c.tzdbVersion()).isNotBlank();
    }

    /** Independent cross-check against the Python explicit-EU-rule conversions of real MT5 bars. */
    @Test
    void matchesPythonReferenceConversions() throws Exception {
        List<String> mismatches = new ArrayList<>();
        int rows = 0;
        try (InputStream in = getClass().getResourceAsStream("/broker-time/mqdemo_python_reference.csv")) {
            assertThat(in).as("fixture present").isNotNull();
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] p = line.split(",");
                long raw = Long.parseLong(p[1]);
                long expected = Long.parseLong(p[2]);
                long actual = c.toUtc(raw).getEpochSecond();
                rows++;
                if (actual != expected && mismatches.size() < 10) mismatches.add(line + " java=" + actual);
            }
        }
        assertThat(rows).isGreaterThan(500);
        assertThat(mismatches).isEmpty();
    }
}
