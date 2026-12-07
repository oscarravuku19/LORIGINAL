package com.loriginal.lft.market;

import com.loriginal.lft.market.dto.IngestResult;
import com.loriginal.lft.market.dto.PythonCandleDto;
import com.loriginal.lft.market.service.CandleService;
import com.loriginal.lft.market.service.LegacyTimeSeriesException;
import com.loriginal.lft.market.service.MarketDataClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * V9 + S4 against the restored test database {@code lft_test} (PostgreSQL, Flyway, ddl-auto=validate).
 *
 * <p>Runs ONLY when {@code LFT_TEST_DB_URL} is exactly {@code jdbc:postgresql://localhost:5432/lft_test};
 * it can never target {@code lft_db}. Every test runs in a transaction that is rolled back, so the
 * SIMULATED bars below (controlled test data, not market data) are never committed. The Python
 * client is a mock: no MT5 access, no order or execution calls.</p>
 */
@EnabledIfEnvironmentVariable(named = "LFT_TEST_DB_URL", matches = "jdbc:postgresql://localhost:5432/lft_test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.datasource.url=jdbc:postgresql://localhost:5432/lft_test")
@Transactional
class LftTestDatabaseIntegrationTest {

    @Autowired private CandleService candleService;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private MarketDataClient client;

    private static long wall(String isoLocal) {
        return LocalDateTime.parse(isoLocal).toEpochSecond(ZoneOffset.UTC);
    }

    private static PythonCandleDto bar(long raw, Boolean current) {
        return new PythonCandleDto(Instant.ofEpochSecond(raw), new BigDecimal("1.15000"), new BigDecimal("1.15100"),
                new BigDecimal("1.14900"), new BigDecimal("1.15050"), 42L, null, 1,
                raw, PythonCandleDto.TIME_BASIS_SERVER_WALL, current);
    }

    private void assertTestDatabase() {
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("lft_test");
    }

    @Test
    void v9IsAppliedAndLegacyRowsAreIntact() {
        assertTestDatabase();
        // V9 applied; V10 (test-only lifecycle tables) may also be present on lft_test.
        assertThat(jdbc.queryForObject("SELECT max(version::int) FROM accounts.flyway_schema_history WHERE success",
                Integer.class)).isGreaterThanOrEqualTo(9);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM accounts.flyway_schema_history WHERE version = '9' AND success",
                Integer.class)).isEqualTo(1);
        Map<String, Object> r = jdbc.queryForMap("""
                SELECT count(*) AS n,
                       count(*) FILTER (WHERE time_status = 'LEGACY_SERVER_WALL') AS legacy,
                       count(*) FILTER (WHERE server_time_raw = extract(epoch FROM open_time)::bigint) AS raw_ok,
                       count(*) FILTER (WHERE tz_rule_id IS NULL) AS rule_null
                FROM market.candles c JOIN market.instruments i ON i.id = c.instrument_id
                WHERE i.symbol = 'EURUSD' AND c.timeframe = 'H1'
                """);
        assertThat(r).containsEntry("n", 877L).containsEntry("legacy", 877L)
                .containsEntry("raw_ok", 877L).containsEntry("rule_null", 877L);
    }

    @Test
    void legacySeriesCannotBeIngested() {
        assertTestDatabase();
        assertThatThrownBy(() -> candleService.ingestCandles("MyBroker", "EURUSD", "H1", null, null, 10))
                .isInstanceOf(LegacyTimeSeriesException.class);
    }

    @Test
    void s4WritesUtcConvertedCandlesAndSkipsTheCurrentBar() {
        assertTestDatabase();
        // SIMULATED M15 bars, winter (+2): wall 08:00/08:15 completed, 08:30 flagged current.
        long a = wall("2026-11-10T08:00"), b = wall("2026-11-10T08:15"), cur = wall("2026-11-10T08:30");
        Instant from = Instant.parse("2026-11-10T06:00:00Z"), to = Instant.parse("2026-11-10T07:00:00Z");
        when(client.getCandlesByServerTime(eq("EURUSD"), eq("M15"), eq(a), eq(wall("2026-11-10T09:00")), anyInt()))
                .thenReturn(List.of(bar(a, false), bar(b, false), bar(cur, true)));

        IngestResult first = candleService.ingestCandles("MyBroker", "EURUSD", "M15", from, to, 100);
        assertThat(first.candlesPersisted()).isEqualTo(2);
        assertThat(first.skippedCurrentBar()).isEqualTo(1);

        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT extract(epoch FROM open_time)::bigint AS utc, server_time_raw, tz_rule_id, time_status
                FROM market.candles c JOIN market.instruments i ON i.id = c.instrument_id
                WHERE i.symbol = 'EURUSD' AND c.timeframe = 'M15' AND c.server_time_raw BETWEEN ? AND ?
                ORDER BY server_time_raw
                """, a, cur); // lft_test also holds committed M15 rows from the earlier live verification
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry("utc", a - 7200).containsEntry("server_time_raw", a)
                .containsEntry("tz_rule_id", "MQDEMO-EET-EU-v1").containsEntry("time_status", "UTC_CONVERTED");
        assertThat(rows.get(1)).containsEntry("utc", b - 7200).containsEntry("server_time_raw", b);

        // Same data again: duplicates, nothing rewritten. Incremental read resumes after the last stored raw.
        IngestResult again = candleService.ingestCandles("MyBroker", "EURUSD", "M15", from, to, 100);
        assertThat(again.candlesPersisted()).isZero();
        assertThat(again.duplicates()).isEqualTo(2);

        long maxRaw = jdbc.queryForObject("""
                SELECT max(server_time_raw) FROM market.candles c JOIN market.instruments i ON i.id = c.instrument_id
                WHERE i.symbol = 'EURUSD' AND c.timeframe = 'M15'""", Long.class);
        assertThat(maxRaw).isGreaterThanOrEqualTo(b);
        when(client.getCandlesByServerTime(eq("EURUSD"), eq("M15"), eq(maxRaw + 1), eq(null), anyInt())).thenReturn(List.of());
        candleService.ingestCandles("MyBroker", "EURUSD", "M15", null, null, 100);
        org.mockito.Mockito.verify(client).getCandlesByServerTime("EURUSD", "M15", maxRaw + 1, null, 100);
    }

    @Test
    void rawTimeUniquenessIsEnforced() {
        assertTestDatabase();
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO market.candles (instrument_id, broker_instrument_id, timeframe, open_time, open_price, high_price,
                       low_price, close_price, server_time_raw, tz_rule_id, time_status)
                SELECT instrument_id, broker_instrument_id, timeframe, open_time - interval '2 hours', open_price, high_price,
                       low_price, close_price, server_time_raw, 'MQDEMO-EET-EU-v1', 'UTC_CONVERTED'
                FROM market.candles WHERE timeframe = 'H1' ORDER BY open_time LIMIT 1
                """)).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_candle_raw");
    }

    @Test
    void writerThatDoesNotSetTheNewColumnsFails() {
        assertTestDatabase();
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO market.candles (instrument_id, broker_instrument_id, timeframe, open_time, open_price, high_price,
                       low_price, close_price)
                SELECT instrument_id, broker_instrument_id, 'M30', open_time, open_price, high_price, low_price, close_price
                FROM market.candles WHERE timeframe = 'H1' ORDER BY open_time LIMIT 1
                """)).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("server_time_raw");
    }
}
