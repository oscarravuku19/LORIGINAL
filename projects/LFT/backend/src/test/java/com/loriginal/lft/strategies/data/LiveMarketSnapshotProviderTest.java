package com.loriginal.lft.strategies.data;

import com.loriginal.lft.market.dto.PythonCandleDto;
import com.loriginal.lft.market.service.MarketDataClient;
import com.loriginal.lft.market.service.MarketDataException;
import com.loriginal.lft.market.time.BrokerTimeConverter;
import com.loriginal.lft.strategies.data.IndicatorProvider.IndicatorUnavailableException;
import com.loriginal.lft.strategies.engine.DataStatus;
import com.loriginal.lft.strategies.engine.IndicatorSpec;
import com.loriginal.lft.strategies.engine.MarketSnapshot;
import com.loriginal.lft.strategies.engine.TimeframeRequirement;
import com.loriginal.lft.strategies.scan.StrategyScanProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Data-quality classification of live (here: SIMULATED S2) bars: current-bar exclusion, UNAVAILABLE,
 * STALE, INSUFFICIENT and INVALID timestamps. The Python client and indicator service are mocks.
 */
class LiveMarketSnapshotProviderTest {

    private static final TimeframeRequirement REQ = new TimeframeRequirement("H1", 10, 5, new IndicatorSpec(List.of(3), 3, 3));
    private static final Instant NOW = Instant.parse("2026-12-07T10:30:00Z");

    private MarketDataClient client;
    private IndicatorProvider indicators;
    private LiveMarketSnapshotProvider provider;

    @BeforeEach
    void setUp() {
        client = mock(MarketDataClient.class);
        indicators = (symbol, tf, bars, spec) -> {
            Map<String, List<BigDecimal>> m = new HashMap<>();
            spec.keys().forEach(k -> m.put(k, new ArrayList<>(Collections.nCopies(bars.size(), BigDecimal.ONE))));
            return m;
        };
        provider = provider(indicators);
    }

    private LiveMarketSnapshotProvider provider(IndicatorProvider ip) {
        return new LiveMarketSnapshotProvider(client, BrokerTimeConverter.metaQuotesDemo(), ip, StrategyScanProperties.defaults());
    }

    /** SIMULATED S2 H1 bar opening at {@code utc} (winter, raw = UTC + 2 h). */
    private static PythonCandleDto bar(String utc, Boolean current) {
        long raw = Instant.parse(utc).getEpochSecond() + 7200;
        return dto(raw, current);
    }

    private static PythonCandleDto dto(long raw, Boolean current) {
        return new PythonCandleDto(Instant.ofEpochSecond(raw), new BigDecimal("1.10000"), new BigDecimal("1.10100"),
                new BigDecimal("1.09900"), new BigDecimal("1.10050"), 10, null, 1, raw, PythonCandleDto.TIME_BASIS_SERVER_WALL, current);
    }

    /** Bars opening 00:00Z..10:00Z on 2026-12-07; the 10:00Z bar is MT5's current bar. */
    private static List<PythonCandleDto> day() {
        List<PythonCandleDto> l = new ArrayList<>();
        for (int h = 0; h <= 10; h++) l.add(bar(String.format("2026-12-07T%02d:00:00Z", h), h == 10));
        return l;
    }

    private void returns(List<PythonCandleDto> bars) {
        when(client.getCandlesByServerTime(any(), any(), isNull(), isNull(), anyInt())).thenReturn(bars);
    }

    private MarketSnapshot snap(Instant now) {
        return provider.snapshot("EURUSD", REQ, now);
    }

    @Test
    void validDataExcludesTheCurrentBarAndConvertsToUtc() {
        returns(day());
        MarketSnapshot s = snap(NOW);

        assertThat(s.quality().status()).isEqualTo(DataStatus.VALID);
        assertThat(s.bars()).hasSize(10);
        assertThat(s.quality().excludedCurrent()).isEqualTo(1);
        assertThat(s.last().openTimeUtc()).isEqualTo(Instant.parse("2026-12-07T09:00:00Z"));
        assertThat(s.last().closeTimeUtc()).isEqualTo(Instant.parse("2026-12-07T10:00:00Z"));
        assertThat(s.last().serverTimeRaw()).isEqualTo(Instant.parse("2026-12-07T11:00:00Z").getEpochSecond());
        assertThat(s.bars()).allMatch(b -> !b.closeTimeUtc().isAfter(NOW));
        assertThat(s.indicators()).containsKeys("EMA_3", "RSI_3", "ATR_3");
        verify(client).getCandlesByServerTime("EURUSD", "H1", null, null, 11); // integer/latest mode only
    }

    @Test
    void barNotYetClosedByTheClockIsExcludedEvenIfNotFlaggedCurrent() {
        List<PythonCandleDto> l = day();
        l.set(10, bar("2026-12-07T10:00:00Z", false)); // flagged complete, but closes at 11:00Z > now
        returns(l);
        MarketSnapshot s = snap(NOW);
        assertThat(s.quality().status()).isEqualTo(DataStatus.VALID);
        assertThat(s.last().openTimeUtc()).isEqualTo(Instant.parse("2026-12-07T09:00:00Z"));
    }

    @Test
    void unknownCompletionOfTheLastBarIsExcluded() {
        List<PythonCandleDto> l = day();
        l.set(10, bar("2026-12-07T10:00:00Z", null));
        returns(l);
        assertThat(snap(NOW).quality().excludedCurrent()).isEqualTo(1);
    }

    // ── UNAVAILABLE ────────────────────────────────────────────────────────

    @Test
    void pythonErrorIsUnavailable() {
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt())).thenThrow(new MarketDataException("HTTP 503"));
        MarketSnapshot s = snap(NOW);
        assertThat(s.quality().status()).isEqualTo(DataStatus.UNAVAILABLE);
        assertThat(s.quality().reasons()).singleElement().asString().contains("HTTP 503");
        assertThat(s.bars()).isEmpty();
    }

    @Test
    void noBarsIsUnavailable() {
        returns(List.of());
        assertThat(snap(NOW).quality().status()).isEqualTo(DataStatus.UNAVAILABLE);
    }

    @Test
    void indicatorServiceFailureIsUnavailable() {
        returns(day());
        provider = provider((s, tf, b, spec) -> { throw new IndicatorUnavailableException("unreachable"); });
        MarketSnapshot s = snap(NOW);
        assertThat(s.quality().status()).isEqualTo(DataStatus.UNAVAILABLE);
        assertThat(s.quality().reasons().getFirst()).contains("indicator service");
    }

    // ── STALE / INSUFFICIENT ───────────────────────────────────────────────

    @Test
    void latestCompletedBarTooOldIsStale() {
        returns(day());
        // last completed bar closed 10:00Z; stale after 10:00 + 3600 s + 300 s grace = 11:05Z
        assertThat(snap(Instant.parse("2026-12-07T11:04:59Z")).quality().status()).isEqualTo(DataStatus.VALID);
        MarketSnapshot s = snap(Instant.parse("2026-12-07T11:05:01Z"));
        assertThat(s.quality().status()).isEqualTo(DataStatus.STALE);
        assertThat(s.quality().reasons().getFirst()).contains("market closed or feed stopped");
    }

    @Test
    void tooFewCompletedBarsIsInsufficient() {
        returns(day().subList(6, 11)); // 4 completed + current
        MarketSnapshot s = snap(NOW);
        assertThat(s.quality().status()).isEqualTo(DataStatus.INSUFFICIENT);
        assertThat(s.quality().reasons().getFirst()).isEqualTo("4 completed bars, at least 5 required");
    }

    @Test
    void indicatorUndefinedAtTheLatestBarIsInsufficient() {
        returns(day());
        provider = provider((s, tf, b, spec) -> {
            Map<String, List<BigDecimal>> m = new HashMap<>();
            spec.keys().forEach(k -> m.put(k, new ArrayList<>(Collections.nCopies(b.size(), BigDecimal.ONE))));
            m.get("ATR_3").set(b.size() - 1, null);
            return m;
        });
        MarketSnapshot s = snap(NOW);
        assertThat(s.quality().status()).isEqualTo(DataStatus.INSUFFICIENT);
        assertThat(s.quality().reasons()).containsExactly("ATR_3 undefined at the latest completed bar");
    }

    // ── INVALID ────────────────────────────────────────────────────────────

    private void assertInvalid(List<PythonCandleDto> bars, String reasonFragment) {
        returns(bars);
        MarketSnapshot s = snap(NOW);
        assertThat(s.quality().status()).isEqualTo(DataStatus.INVALID);
        assertThat(s.quality().reasons().getFirst()).contains(reasonFragment);
        assertThat(s.bars()).isEmpty();
    }

    @Test
    void misalignedRawTimeIsInvalid() {
        List<PythonCandleDto> l = day();
        PythonCandleDto b = l.get(3);
        l.set(3, dto(b.serverTimeRaw() + 60, false));
        assertInvalid(l, "not aligned");
    }

    @Test
    void duplicateOrDescendingBarsAreInvalid() {
        List<PythonCandleDto> l = day();
        l.set(4, l.get(3));
        assertInvalid(l, "strictly ascending");
    }

    @Test
    void missingRawTimeIsInvalid() {
        List<PythonCandleDto> l = day();
        PythonCandleDto b = l.get(2);
        l.set(2, new PythonCandleDto(b.openTime(), b.open(), b.high(), b.low(), b.close(), 1, null, 1, null, null, false));
        assertInvalid(l, "server_time_raw");
    }

    @Test
    void openTimeDisagreeingWithRawIsInvalid() {
        List<PythonCandleDto> l = day();
        PythonCandleDto b = l.get(2);
        l.set(2, new PythonCandleDto(b.openTime().minusSeconds(7200), b.open(), b.high(), b.low(), b.close(), 1, null, 1,
                b.serverTimeRaw(), PythonCandleDto.TIME_BASIS_SERVER_WALL, false));
        assertInvalid(l, "disagrees");
    }

    @Test
    void unexpectedTimeBasisIsInvalid() {
        List<PythonCandleDto> l = day();
        PythonCandleDto b = l.get(2);
        l.set(2, new PythonCandleDto(b.openTime(), b.open(), b.high(), b.low(), b.close(), 1, null, 1,
                b.serverTimeRaw(), "UTC", false));
        assertInvalid(l, "time_basis");
    }

    @Test
    void futureBarIsInvalid() {
        List<PythonCandleDto> l = day();
        l.set(10, bar("2026-12-07T10:00:00Z", false));
        l.add(bar("2026-12-07T13:00:00Z", false)); // opens 2.5 h after "now"
        assertInvalid(l, "in the future");
    }

    @Test
    void currentFlagBeforeTheLastBarIsInvalid() {
        List<PythonCandleDto> l = day();
        l.set(5, bar("2026-12-07T05:00:00Z", true));
        assertInvalid(l, "not the latest bar");
    }

    @Test
    void inconsistentOhlcIsInvalid() {
        List<PythonCandleDto> l = day();
        PythonCandleDto b = l.get(2);
        l.set(2, new PythonCandleDto(b.openTime(), new BigDecimal("1.2"), new BigDecimal("1.1"), new BigDecimal("1.0"),
                new BigDecimal("1.05"), 1, null, 1, b.serverTimeRaw(), PythonCandleDto.TIME_BASIS_SERVER_WALL, false));
        assertInvalid(l, "inconsistent OHLC");
    }

    @Test
    void barInADstGapIsInvalid() {
        // 2026-03-29 03:00 server wall clock does not exist (EU spring change). Simulated bar only.
        long gap = LocalDateTime.parse("2026-03-29T03:00").toEpochSecond(ZoneOffset.UTC);
        returns(List.of(dto(gap - 7200, false), dto(gap - 3600, false), dto(gap, false)));
        MarketSnapshot s = provider.snapshot("EURUSD", REQ, Instant.parse("2026-03-29T06:00:00Z"));
        assertThat(s.quality().status()).isEqualTo(DataStatus.INVALID);
        assertThat(s.quality().reasons().getFirst()).contains("DST conversion refused");
    }

    @Test
    void unsupportedTimeframeIsInvalid() {
        MarketSnapshot s = provider.snapshot("EURUSD", new TimeframeRequirement("W1", 10, 5, new IndicatorSpec(List.of(), null, null)), NOW);
        assertThat(s.quality().status()).isEqualTo(DataStatus.INVALID);
    }
}
