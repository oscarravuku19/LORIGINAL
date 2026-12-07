package com.loriginal.lft.market.dto;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** The S2 Python candle response must deserialise with its raw-time fields mapped (S4). */
class PythonCandleDtoCompatibilityTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void mapsS2FieldsAndKeepsLegacyMapping() throws Exception {
        String json = """
                {"open_time":"2026-12-04T23:00:00Z","open":"1.08293","high":"1.08305","low":"1.08260","close":"1.08271",
                 "tick_volume":13830,"real_volume":null,"spread":2,
                 "server_time_raw":1796425200,"time_basis":"BROKER_SERVER_WALL_CLOCK","is_current_bar":false}
                """;
        PythonCandleDto dto = mapper.readValue(json, PythonCandleDto.class);
        assertThat(dto.openTime()).isEqualTo(Instant.parse("2026-12-04T23:00:00Z"));
        assertThat(dto.close()).isEqualByComparingTo(new BigDecimal("1.08271"));
        assertThat(dto.tickVolume()).isEqualTo(13830L);
        assertThat(dto.serverTimeRaw()).isEqualTo(1_796_425_200L);
        assertThat(dto.timeBasis()).isEqualTo(PythonCandleDto.TIME_BASIS_SERVER_WALL);
        assertThat(dto.isCurrentBar()).isFalse();
    }

    @Test
    void preS2ResponseLeavesRawFieldsNullAndUnknownFieldsAreIgnored() throws Exception {
        String json = """
                {"open_time":"2026-12-04T23:00:00Z","open":"1.08293","high":"1.08305","low":"1.08260","close":"1.08271",
                 "tick_volume":13830,"some_future_field":"x"}
                """;
        PythonCandleDto dto = mapper.readValue(json, PythonCandleDto.class);
        assertThat(dto.serverTimeRaw()).isNull();
        assertThat(dto.timeBasis()).isNull();
        assertThat(dto.isCurrentBar()).isNull();
    }
}
