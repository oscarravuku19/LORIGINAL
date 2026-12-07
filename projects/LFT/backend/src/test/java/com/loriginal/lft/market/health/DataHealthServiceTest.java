package com.loriginal.lft.market.health;

import com.loriginal.lft.market.dto.PythonCandleDto;
import com.loriginal.lft.market.dto.PythonTickDto;
import com.loriginal.lft.market.health.DataHealthResponse.BarHealth;
import com.loriginal.lft.market.service.MarketDataClient;
import com.loriginal.lft.market.service.MarketDataException;
import com.loriginal.lft.market.tick.TickClient;
import com.loriginal.lft.market.tick.TickService;
import com.loriginal.lft.market.tick.TickUnavailableException;
import com.loriginal.lft.market.time.BrokerTimeConverter;
import com.loriginal.lft.strategies.scan.StrategyScanProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Data health classification with mocked Python clients and a fixed clock. */
class DataHealthServiceTest {

    private static final String BASIS = PythonCandleDto.TIME_BASIS_SERVER_WALL;
    /** Monday 2026-12-07 10:09:40 UTC = 12:09:40 broker wall (+2 h). */
    private static final Instant NOW = Instant.parse("2026-12-07T10:09:40Z");

    private MarketDataClient candles;
    private TickClient tickClient;
    private DataHealthService service;

    @BeforeEach
    void setUp() {
        candles = mock(MarketDataClient.class);
        tickClient = mock(TickClient.class);
        service = serviceAt(NOW);
    }

    private DataHealthService serviceAt(Instant now) {
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        BrokerTimeConverter conv = BrokerTimeConverter.metaQuotesDemo();
        TickService ticks = new TickService(tickClient, conv, clock, 120, 10);
        return new DataHealthService(candles, ticks, conv, clock, StrategyScanProperties.defaults());
    }

    private static long raw(int y, int mo, int d, int h, int mi) {
        return LocalDateTime.of(y, mo, d, h, mi).toEpochSecond(ZoneOffset.UTC);
    }

    private static PythonCandleDto bar(long raw, Boolean current) {
        return new PythonCandleDto(Instant.ofEpochSecond(raw), new BigDecimal("1.10"), new BigDecimal("1.12"),
                new BigDecimal("1.09"), new BigDecimal("1.11"), 100, null, 3, raw, BASIS, current);
    }

    /** Four bars of the timeframe ending with the forming bar at {@code currentRaw}. */
    private static List<PythonCandleDto> series(long currentRaw, long tf) {
        List<PythonCandleDto> l = new ArrayList<>();
        for (int i = 3; i >= 1; i--) l.add(bar(currentRaw - i * tf, false));
        l.add(bar(currentRaw, true));
        return l;
    }

    private void freshTick(String symbol) {
        long r = raw(2026, 12, 7, 12, 9, 36);
        when(tickClient.fetch(symbol)).thenReturn(new PythonTickDto(Instant.ofEpochSecond(r), new BigDecimal("1.1"),
                new BigDecimal("1.2"), null, 3, 5, r * 1000 + 100, r, BASIS));
    }

    private static long raw(int y, int mo, int d, int h, int mi, int s) {
        return LocalDateTime.of(y, mo, d, h, mi, s).toEpochSecond(ZoneOffset.UTC);
    }

    private void freshBars(String symbol) {
        when(candles.getCandlesByServerTime(eq(symbol), eq("H1"), isNull(), isNull(), anyInt()))
                .thenReturn(series(raw(2026, 12, 7, 12, 0), 3600));
        when(candles.getCandlesByServerTime(eq(symbol), eq("H4"), isNull(), isNull(), anyInt()))
                .thenReturn(series(raw(2026, 12, 7, 12, 0), 14_400));
    }

    @Test
    void freshSymbolReportsLatestCompletedBarsInUtc() {
        freshTick("EURUSD");
        freshBars("EURUSD");
        DataHealthResponse r = service.health(List.of("eurusd"));
        assertThat(r.status()).isEqualTo(HealthStatus.FRESH);
        assertThat(r.brokerTimeRule()).isEqualTo("MQDEMO-EET-EU-v1");
        assertThat(r.generatedAt()).isEqualTo(NOW);
        var s = r.symbols().getFirst();
        assertThat(s.symbol()).isEqualTo("EURUSD");
        assertThat(s.tick().status().name()).isEqualTo("FRESH");
        // H1: the forming bar opens 10:00 UTC; the latest completed one opens 09:00 UTC and closed 10:00 UTC
        BarHealth h1 = s.h1();
        assertThat(h1.status()).isEqualTo(HealthStatus.FRESH);
        assertThat(h1.latestBarOpenUtc()).isEqualTo(Instant.parse("2026-12-07T09:00:00Z"));
        assertThat(h1.latestBarCloseUtc()).isEqualTo(Instant.parse("2026-12-07T10:00:00Z"));
        assertThat(h1.ageSeconds()).isEqualTo(580L);
        assertThat(h1.barsReturned()).isEqualTo(4);
        // H4: the forming bar opens 12:00 wall = 10:00 UTC; latest completed opened 06:00 UTC, closed 10:00 UTC
        assertThat(s.h4().latestBarOpenUtc()).isEqualTo(Instant.parse("2026-12-07T06:00:00Z"));
        assertThat(s.h4().status()).isEqualTo(HealthStatus.FRESH);
    }

    @Test
    void barsClosedLongAgoAreStaleAndMakeTheSymbolStale() {
        freshTick("USDCHF");
        // last data is Friday 2026-12-04 21:00 wall: forming bar 22:00 wall, market closed since
        long cur = raw(2026, 12, 4, 22, 0);
        when(candles.getCandlesByServerTime(eq("USDCHF"), eq("H1"), isNull(), isNull(), anyInt())).thenReturn(series(cur, 3600));
        when(candles.getCandlesByServerTime(eq("USDCHF"), eq("H4"), isNull(), isNull(), anyInt()))
                .thenReturn(series(raw(2026, 12, 4, 20, 0), 14_400));
        DataHealthResponse r = service.health(List.of("USDCHF"));
        var s = r.symbols().getFirst();
        assertThat(s.h1().status()).isEqualTo(HealthStatus.STALE);
        assertThat(s.h1().reason()).contains("market closed or feed stopped");
        assertThat(s.h1().latestBarOpenUtc()).isEqualTo(Instant.parse("2026-12-04T19:00:00Z"));
        assertThat(s.h4().status()).isEqualTo(HealthStatus.STALE);
        assertThat(s.status()).isEqualTo(HealthStatus.STALE);
        assertThat(r.status()).isEqualTo(HealthStatus.STALE);
    }

    @Test
    void staleGraceBoundaryIsInclusive() {
        // H1 completed bar closed at 10:00 UTC; limit = 3600 + 300 s => still FRESH at 11:05:00, STALE one second later
        freshTick("EURUSD");
        freshBars("EURUSD");
        BarHealth atLimit = serviceAt(Instant.parse("2026-12-07T11:05:00Z")).bars("EURUSD", "H1", Instant.parse("2026-12-07T11:05:00Z"));
        // the bar flagged as MT5's current bar is never counted, even when the clock says it has closed
        assertThat(atLimit.status()).isEqualTo(HealthStatus.FRESH);
        BarHealth past = serviceAt(Instant.parse("2026-12-07T11:05:01Z")).bars("EURUSD", "H1", Instant.parse("2026-12-07T11:05:01Z"));
        assertThat(past.status()).isEqualTo(HealthStatus.STALE);
    }

    @Test
    void emptyBarsAreUnavailable() {
        freshTick("XXXUSD");
        when(candles.getCandlesByServerTime(eq("XXXUSD"), any(), isNull(), isNull(), anyInt())).thenReturn(List.of());
        var s = service.health(List.of("XXXUSD")).symbols().getFirst();
        assertThat(s.h1().status()).isEqualTo(HealthStatus.UNAVAILABLE);
        assertThat(s.h1().reason()).contains("no bars returned");
        assertThat(s.status()).isEqualTo(HealthStatus.UNAVAILABLE);
    }

    @Test
    void serviceErrorsAreUnavailableNotEmpty() {
        when(tickClient.fetch("EURUSD")).thenThrow(new TickUnavailableException("down"));
        when(candles.getCandlesByServerTime(any(), any(), any(), any(), anyInt())).thenThrow(new MarketDataException("boom"));
        DataHealthResponse r = service.health(List.of("EURUSD"));
        assertThat(r.status()).isEqualTo(HealthStatus.UNAVAILABLE);
        assertThat(r.symbols().getFirst().tick().status().name()).isEqualTo("UNAVAILABLE");
        assertThat(r.symbols().getFirst().h1().reason()).contains("market-data service error: boom");
    }

    @Test
    void contractViolationsAreInvalid() {
        freshTick("EURUSD");
        // misaligned raw (12:00:30), not aligned to the hour
        long r = raw(2026, 12, 7, 12, 0) + 30;
        when(candles.getCandlesByServerTime(eq("EURUSD"), eq("H1"), isNull(), isNull(), anyInt())).thenReturn(List.of(bar(r, true)));
        when(candles.getCandlesByServerTime(eq("EURUSD"), eq("H4"), isNull(), isNull(), anyInt())).thenReturn(series(raw(2026, 12, 7, 12, 0), 14_400));
        DataHealthResponse res = service.health(List.of("EURUSD"));
        assertThat(res.symbols().getFirst().h1().status()).isEqualTo(HealthStatus.INVALID);
        assertThat(res.symbols().getFirst().h1().reason()).contains("not aligned");
        assertThat(res.status()).isEqualTo(HealthStatus.INVALID);
    }

    @Test
    void missingRawTimeAndNonAscendingBarsAreInvalid() {
        PythonCandleDto noRaw = new PythonCandleDto(Instant.parse("2026-12-07T12:00:00Z"), BigDecimal.ONE, BigDecimal.ONE,
                BigDecimal.ONE, BigDecimal.ONE, 1, null, 0, null, BASIS, true);
        assertThat(service.bars("EURUSD", "H1", NOW).status()).isEqualTo(HealthStatus.UNAVAILABLE); // unstubbed mock -> empty list
        when(candles.getCandlesByServerTime(eq("EURUSD"), eq("H1"), isNull(), isNull(), anyInt())).thenReturn(List.of(noRaw));
        assertThat(service.bars("EURUSD", "H1", NOW).reason()).contains("server_time_raw");
        long a = raw(2026, 12, 7, 11, 0), b = raw(2026, 12, 7, 10, 0);
        when(candles.getCandlesByServerTime(eq("EURUSD"), eq("H1"), isNull(), isNull(), anyInt())).thenReturn(List.of(bar(a, false), bar(b, true)));
        assertThat(service.bars("EURUSD", "H1", NOW).reason()).contains("strictly ascending");
    }

    @Test
    void barInTheFutureIsInvalid() {
        long future = raw(2026, 12, 7, 15, 0); // opens 13:00 UTC, three hours ahead
        when(candles.getCandlesByServerTime(eq("EURUSD"), eq("H1"), isNull(), isNull(), anyInt())).thenReturn(series(future, 3600));
        BarHealth b = service.bars("EURUSD", "H1", NOW);
        assertThat(b.status()).isEqualTo(HealthStatus.INVALID);
        assertThat(b.reason()).contains("in the future");
    }

    @Test
    void dstGapBarIsInvalid() {
        long gap = raw(2026, 3, 29, 3, 0); // does not exist in Europe/Athens
        Instant now = Instant.parse("2026-03-29T01:30:00Z");
        when(candles.getCandlesByServerTime(eq("EURUSD"), eq("H1"), isNull(), isNull(), anyInt())).thenReturn(List.of(bar(gap, true)));
        BarHealth b = serviceAt(now).bars("EURUSD", "H1", now);
        assertThat(b.status()).isEqualTo(HealthStatus.INVALID);
        assertThat(b.reason()).contains("DST conversion refused");
    }

    @Test
    void currentFlagOnANonLatestBarIsInvalid() {
        long r = raw(2026, 12, 7, 12, 0);
        when(candles.getCandlesByServerTime(eq("EURUSD"), eq("H1"), isNull(), isNull(), anyInt()))
                .thenReturn(List.of(bar(r - 3600, true), bar(r, true)));
        assertThat(service.bars("EURUSD", "H1", NOW).reason()).contains("not the latest bar");
    }

    @Test
    void barsWithoutCurrentFlagAreNeverTrustedAsCompleted() {
        long r = raw(2026, 12, 7, 12, 0);
        when(candles.getCandlesByServerTime(eq("EURUSD"), eq("H1"), isNull(), isNull(), anyInt()))
                .thenReturn(List.of(bar(r - 7200, null), bar(r - 3600, null)));
        BarHealth b = service.bars("EURUSD", "H1", NOW);
        assertThat(b.status()).isEqualTo(HealthStatus.UNAVAILABLE);
        assertThat(b.reason()).contains("no completed bar");
    }

    @Test
    void overallIsTheWorstSymbolAndOrderIsPreserved() {
        freshTick("EURUSD");
        freshBars("EURUSD");
        when(tickClient.fetch("USDCHF")).thenThrow(new TickUnavailableException("down"));
        freshBars("USDCHF");
        DataHealthResponse r = service.health(List.of("EURUSD", "USDCHF", "EURUSD"));
        assertThat(r.symbols()).extracting(DataHealthResponse.SymbolHealth::symbol).containsExactly("EURUSD", "USDCHF");
        assertThat(r.symbols().get(0).status()).isEqualTo(HealthStatus.FRESH);
        assertThat(r.symbols().get(1).status()).isEqualTo(HealthStatus.UNAVAILABLE);
        assertThat(r.status()).isEqualTo(HealthStatus.UNAVAILABLE);
    }

    @Test
    void healthStatusOrdering() {
        assertThat(HealthStatus.worst(HealthStatus.FRESH, HealthStatus.STALE)).isEqualTo(HealthStatus.STALE);
        assertThat(HealthStatus.worst(HealthStatus.UNAVAILABLE, HealthStatus.STALE)).isEqualTo(HealthStatus.UNAVAILABLE);
        assertThat(HealthStatus.worst(HealthStatus.UNAVAILABLE, HealthStatus.INVALID)).isEqualTo(HealthStatus.INVALID);
    }

    @Test
    void defaultsToScanSymbolsAndValidatesInput() {
        assertThat(service.normalise(null)).containsExactly("EURUSD", "GBPUSD", "USDJPY", "USDCHF", "USDCAD", "AUDUSD", "NZDUSD", "XAUUSD");
        assertThat(service.normalise(List.of(" ", ""))).hasSize(8);
        assertThat(service.normalise(List.of("usdchf", "EURUSD"))).containsExactly("USDCHF", "EURUSD");
        assertThatThrownBy(() -> service.normalise(List.of("EURUSD", "../x"))).isInstanceOf(IllegalArgumentException.class);
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 31; i++) many.add("SYM" + i);
        assertThatThrownBy(() -> service.normalise(many)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("At most 30");
    }

    @Test
    void controllerReturns400ForBadInput() {
        DataHealthController c = new DataHealthController(service);
        assertThat(c.dataHealth(List.of("../x")).getStatusCode().value()).isEqualTo(400);
    }
}
