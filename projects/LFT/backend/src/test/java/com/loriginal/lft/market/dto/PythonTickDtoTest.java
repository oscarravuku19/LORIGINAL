package com.loriginal.lft.market.dto;

import com.loriginal.lft.market.time.BrokerTimeConverter;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** C6: tick times keep millisecond precision and are converted with the broker rule. */
class PythonTickDtoTest {

    private final BrokerTimeConverter c = BrokerTimeConverter.metaQuotesDemo();
    private final JsonMapper mapper = JsonMapper.builder().build();

    private static PythonTickDto tick(Long raw, Long msc) {
        return new PythonTickDto(raw == null ? null : Instant.ofEpochSecond(raw), null, null, null, null, 5,
                msc, raw, PythonCandleDto.TIME_BASIS_SERVER_WALL);
    }

    @Test
    void liveS2TickJsonKeepsMillisecondsAndConvertsWinterOffset() throws Exception {
        // Shape of the live S2 /ticks response (Test A first EURUSD tick, 2026-12-07).
        String json = """
                {"time":"2026-12-07T09:03:45Z","bid":"1.08301","ask":"1.08303","last":null,"spread_points":2,"digits":5,
                 "time_msc":1796634225499,"server_time_raw":1796634225,"time_basis":"BROKER_SERVER_WALL_CLOCK"}
                """;
        PythonTickDto t = mapper.readValue(json, PythonTickDto.class);
        assertThat(t.utcTime(c)).isEqualTo(Instant.parse("2026-12-07T07:03:45.499Z"));
    }

    @Test
    void summerTickUsesPlus3() {
        long raw = LocalDateTime.parse("2026-07-15T10:00:00").toEpochSecond(ZoneOffset.UTC);
        assertThat(tick(raw, raw * 1000 + 7).utcTime(c)).isEqualTo(Instant.parse("2026-07-15T07:00:00.007Z"));
    }

    @Test
    void withoutTimeMscOnlySecondsAreUsedNothingIsInvented() {
        assertThat(tick(1_796_634_225L, null).utcTime(c)).isEqualTo(Instant.parse("2026-12-07T07:03:45Z"));
    }

    @Test
    void inconsistentOrMissingRawTimesAreRefused() {
        assertThatThrownBy(() -> tick(1_796_634_225L, 1_796_634_226_000L).utcTime(c)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> tick(null, null).utcTime(c)).isInstanceOf(IllegalStateException.class);
    }
}
