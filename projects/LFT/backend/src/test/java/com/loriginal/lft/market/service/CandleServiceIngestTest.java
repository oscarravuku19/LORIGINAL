package com.loriginal.lft.market.service;

import com.loriginal.lft.market.dto.IngestResult;
import com.loriginal.lft.market.dto.PythonCandleDto;
import com.loriginal.lft.market.dto.PythonMt5StatusDto;
import com.loriginal.lft.market.entity.BrokerInstrument;
import com.loriginal.lft.market.entity.Candle;
import com.loriginal.lft.market.entity.Instrument;
import com.loriginal.lft.market.entity.TimeStatus;
import com.loriginal.lft.market.repository.BrokerInstrumentRepository;
import com.loriginal.lft.market.repository.CandleRepository;
import com.loriginal.lft.market.repository.InstrumentRepository;
import com.loriginal.lft.market.repository.MarketDataSyncRepository;
import com.loriginal.lft.market.time.BrokerTimeConverter;
import com.loriginal.lft.market.time.BrokerTimeConverter.BrokerTimeException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * S4 ingestion: raw broker time -> UTC, request bounds, forming bars, duplicates and conflicts.
 * Uses the real {@link BrokerTimeConverter} and {@link CandleValidationService}; the Python client
 * and repositories are mocks returning SIMULATED bars (controlled test data, not market data).
 */
class CandleServiceIngestTest {

    private static final String BROKER = "MyBroker";
    private static final String SYMBOL = "EURUSD";

    private final BrokerTimeConverter converter = BrokerTimeConverter.metaQuotesDemo();
    private CandleRepository candles;
    private MarketDataClient client;
    private BrokerInstrument bi;

    @SuppressWarnings("unchecked")
    private final ArgumentCaptor<List<Candle>> saved = ArgumentCaptor.forClass((Class<List<Candle>>) (Class<?>) List.class);

    @BeforeEach
    void setUp() {
        candles = mock(CandleRepository.class);
        client = mock(MarketDataClient.class);
        when(client.getMt5Status()).thenReturn(Optional.of(
                new PythonMt5StatusDto(true, "connected", "MetaQuotes-Demo", null)));
        Instrument inst = new Instrument();
        inst.setId(UUID.randomUUID());
        inst.setSymbol(SYMBOL);
        bi = new BrokerInstrument();
        bi.setId(UUID.randomUUID());
        bi.setInstrument(inst);
        bi.setBrokerName(BROKER);
        bi.setBrokerSymbol(SYMBOL);
    }

    private CandleService service(String now) {
        Clock clock = Clock.fixed(Instant.parse(now), ZoneOffset.UTC);
        BrokerInstrumentRepository bir = mock(BrokerInstrumentRepository.class);
        when(bir.findByBrokerNameAndBrokerSymbol(BROKER, SYMBOL)).thenReturn(Optional.of(bi));
        MarketDataSyncRepository sync = mock(MarketDataSyncRepository.class);
        when(sync.findByBrokerInstrumentIdAndTimeframe(any(), anyString())).thenReturn(Optional.empty());
        when(candles.findByServerTimeRaws(any(), anyString(), anyCollection())).thenReturn(List.of());
        when(candles.findMaxServerTimeRaw(any(), anyString())).thenReturn(Optional.empty());
        when(candles.findLatestCandleTime(any(), anyString())).thenReturn(Optional.empty());
        return new CandleService(candles, mock(InstrumentRepository.class), bir, sync, client,
                new CandleValidationService(clock), converter, clock);
    }

    static long wall(String isoLocal) {
        return LocalDateTime.parse(isoLocal).toEpochSecond(ZoneOffset.UTC);
    }

    /** SIMULATED S2 bar: legacy open_time = raw rendered with Z, as the Python service does. */
    static PythonCandleDto bar(long raw, Boolean current) {
        return new PythonCandleDto(Instant.ofEpochSecond(raw), new BigDecimal("1.08000"), new BigDecimal("1.08100"),
                new BigDecimal("1.07900"), new BigDecimal("1.08050"), 100L, null, 2,
                raw, PythonCandleDto.TIME_BASIS_SERVER_WALL, current);
    }

    private List<Candle> savedCandles() {
        verify(candles).saveAll(saved.capture());
        return saved.getValue();
    }

    // ── C1: conversion ─────────────────────────────────────────────────────

    @Test
    void winterBarIsStoredAsUtcPlus2WithRawRuleAndStatus() {
        long raw = wall("2026-12-07T08:00"); // 1796630400
        when(client.getCandlesByServerTime(eq(SYMBOL), eq("H1"), any(), any(), anyInt()))
                .thenReturn(List.of(bar(raw, false)));

        IngestResult r = service("2026-12-07T10:00:00Z").ingestCandles(BROKER, SYMBOL, "H1",
                Instant.parse("2026-12-07T06:00:00Z"), Instant.parse("2026-12-07T08:00:00Z"), 500);

        Candle c = savedCandles().getFirst();
        assertThat(raw).isEqualTo(1_796_630_400L);
        assertThat(c.getOpenTime()).isEqualTo(Instant.parse("2026-12-07T06:00:00Z"));
        assertThat(c.getServerTimeRaw()).isEqualTo(raw);
        assertThat(c.getTzRuleId()).isEqualTo("MQDEMO-EET-EU-v1");
        assertThat(c.getTimeStatus()).isEqualTo(TimeStatus.UTC_CONVERTED);
        assertThat(r.candlesPersisted()).isEqualTo(1);
    }

    @Test
    void summerBarIsStoredAsUtcPlus3() {
        long raw = wall("2026-07-15T10:00");
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt())).thenReturn(List.of(bar(raw, false)));

        service("2026-07-15T12:00:00Z").ingestCandles(BROKER, SYMBOL, "H1",
                Instant.parse("2026-07-15T07:00:00Z"), Instant.parse("2026-07-15T08:00:00Z"), 500);

        assertThat(savedCandles().getFirst().getOpenTime()).isEqualTo(Instant.parse("2026-07-15T07:00:00Z"));
    }

    @Test
    void barInDstGapFailsTheWholeRequestAndStoresNothing() {
        long gap = wall("2026-03-29T03:30");
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of(bar(wall("2026-03-29T02:00"), false), bar(gap, false)));

        assertThatThrownBy(() -> service("2026-04-01T00:00:00Z").ingestCandles(BROKER, SYMBOL, "M30", null, null, 500))
                .isInstanceOf(BrokerTimeException.class);
        verify(candles, never()).saveAll(any());
    }

    @Test
    void barInDstOverlapFailsTheWholeRequestAndStoresNothing() {
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of(bar(wall("2026-10-25T03:00"), false)));

        assertThatThrownBy(() -> service("2026-11-01T00:00:00Z").ingestCandles(BROKER, SYMBOL, "H1", null, null, 500))
                .isInstanceOf(BrokerTimeException.class)
                .satisfies(e -> assertThat(((BrokerTimeException) e).kind()).isEqualTo(BrokerTimeException.Kind.OVERLAP));
        verify(candles, never()).saveAll(any());
    }

    // ── C2: request bounds ─────────────────────────────────────────────────

    @Test
    void utcBoundsAreSentAsRawServerTimeHalfOpen() {
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt())).thenReturn(List.of());
        service("2026-12-07T10:00:00Z").ingestCandles(BROKER, SYMBOL, "H1",
                Instant.parse("2026-12-07T06:00:00Z"), Instant.parse("2026-12-07T08:00:00Z"), 500);
        verify(client).getCandlesByServerTime(SYMBOL, "H1", 1_796_630_400L, 1_796_637_600L, 500);

        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt())).thenReturn(List.of());
        service("2026-07-16T00:00:00Z").ingestCandles(BROKER, SYMBOL, "H1",
                Instant.parse("2026-07-15T07:00:00Z"), null, 500);
        verify(client).getCandlesByServerTime(SYMBOL, "H1", wall("2026-07-15T10:00"), null, 500);
    }

    // ── C5: future check on converted UTC ──────────────────────────────────

    @Test
    void justClosedBarIsAcceptedAlthoughItsWallClockLabelIsAheadOfNow() {
        // Wall 09:00 = 07:00Z, closed at 08:00Z. Its legacy label 09:00Z is "in the future" at 08:00:30Z.
        long raw = wall("2026-12-07T09:00");
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt())).thenReturn(List.of(bar(raw, false)));

        IngestResult r = service("2026-12-07T08:00:30Z").ingestCandles(BROKER, SYMBOL, "H1", null, null, 500);

        assertThat(r.rejected()).isZero();
        assertThat(r.candlesPersisted()).isEqualTo(1);
    }

    @Test
    void barWhoseUtcTimeIsInTheFutureIsRejected() {
        long raw = wall("2026-12-07T12:00"); // 10:00Z, but now is 08:00Z
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt())).thenReturn(List.of(bar(raw, false)));

        IngestResult r = service("2026-12-07T08:00:00Z").ingestCandles(BROKER, SYMBOL, "M1", null, null, 500);

        assertThat(r.candlesPersisted()).isZero();
        // Not closed by the clock either: never persisted.
        assertThat(r.skippedCurrentBar() + r.rejected()).isEqualTo(1);
    }

    // ── forming bar ────────────────────────────────────────────────────────

    @Test
    void currentAndUnconfirmedBarsAreNotPersisted() {
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt())).thenReturn(List.of(
                bar(wall("2026-12-07T06:00"), false),
                bar(wall("2026-12-07T07:00"), null),   // unknown -> not persisted
                bar(wall("2026-12-07T08:00"), true))); // MT5 current bar

        IngestResult r = service("2026-12-07T10:00:00Z").ingestCandles(BROKER, SYMBOL, "H1", null, null, 500);

        assertThat(r.candlesPersisted()).isEqualTo(1);
        assertThat(r.skippedCurrentBar()).isEqualTo(2);
        assertThat(savedCandles()).extracting(Candle::getServerTimeRaw).containsExactly(wall("2026-12-07T06:00"));
    }

    @Test
    void barFlaggedCompleteButNotYetEndedByTheClockIsNotPersisted() {
        // 08:00Z bar (wall 10:00) ends 09:00Z; now 08:30Z.
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of(bar(wall("2026-12-07T10:00"), false)));
        IngestResult r = service("2026-12-07T08:30:00Z").ingestCandles(BROKER, SYMBOL, "H1", null, null, 500);
        assertThat(r.candlesPersisted()).isZero();
        assertThat(r.skippedCurrentBar()).isEqualTo(1);
    }

    // ── D13: incremental ingestion moves forward ───────────────────────────

    @Test
    void incrementalIngestionResumesAfterTheLatestStoredRawTime() {
        CandleService s = service("2026-12-07T10:00:00Z");
        when(candles.findMaxServerTimeRaw(bi.getId(), "H1")).thenReturn(Optional.of(1_796_630_400L));
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt())).thenReturn(List.of());

        s.ingestCandles(BROKER, SYMBOL, "H1", null, null, 500);

        verify(client).getCandlesByServerTime(SYMBOL, "H1", 1_796_630_401L, null, 500);
    }

    @Test
    void emptySeriesWithoutFromRequestsTheMostRecentBars() {
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt())).thenReturn(List.of());
        service("2026-12-07T10:00:00Z").ingestCandles(BROKER, SYMBOL, "H1", null, null, 200);
        verify(client).getCandlesByServerTime(eq(SYMBOL), eq("H1"), isNull(), isNull(), eq(200));
    }

    // ── legacy protection ──────────────────────────────────────────────────

    @Test
    void legacySeriesIsNeverWrittenAndPythonIsNotCalled() {
        CandleService s = service("2026-12-07T10:00:00Z");
        when(candles.existsByInstrumentIdAndTimeframeAndTimeStatus(bi.getInstrument().getId(), "H1",
                TimeStatus.LEGACY_SERVER_WALL)).thenReturn(true);

        assertThatThrownBy(() -> s.ingestCandles(BROKER, SYMBOL, "H1", null, null, 500))
                .isInstanceOf(LegacyTimeSeriesException.class);
        verify(client, never()).getCandlesByServerTime(any(), any(), any(), any(), anyInt());
        verify(candles, never()).saveAll(any());
    }

    // ── duplicates and conflicts ───────────────────────────────────────────

    private Candle stored(PythonCandleDto d, String utc) {
        Candle c = new Candle();
        c.setServerTimeRaw(d.serverTimeRaw());
        c.setOpenTime(Instant.parse(utc));
        c.setTzRuleId("MQDEMO-EET-EU-v1");
        c.setTimeStatus(TimeStatus.UTC_CONVERTED);
        c.setOpenPrice(d.open());
        c.setHighPrice(d.high());
        c.setLowPrice(d.low());
        c.setClosePrice(d.close());
        c.setTickVolume(d.tickVolume());
        c.setRealVolume(d.realVolume());
        c.setSpread(d.spread());
        return c;
    }

    @Test
    void identicalStoredBarIsADuplicateAndDifferentStoredBarIsAConflictNeitherIsRewritten() {
        PythonCandleDto same = bar(wall("2026-12-07T06:00"), false);
        PythonCandleDto changed = bar(wall("2026-12-07T07:00"), false);
        PythonCandleDto fresh = bar(wall("2026-12-07T08:00"), false);
        CandleService s = service("2026-12-07T10:00:00Z");
        Candle storedChanged = stored(changed, "2026-12-07T05:00:00Z");
        storedChanged.setClosePrice(new BigDecimal("1.07990"));
        when(candles.findByServerTimeRaws(any(), anyString(), anyCollection()))
                .thenReturn(List.of(stored(same, "2026-12-07T04:00:00Z"), storedChanged));
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt())).thenReturn(List.of(same, changed, fresh));

        IngestResult r = s.ingestCandles(BROKER, SYMBOL, "H1", null, null, 500);

        assertThat(r.duplicates()).isEqualTo(1);
        assertThat(r.conflicts()).isEqualTo(1);
        assertThat(r.candlesPersisted()).isEqualTo(1);
        assertThat(r.message()).contains("CONFLICTING");
        assertThat(savedCandles()).extracting(Candle::getServerTimeRaw).containsExactly(fresh.serverTimeRaw());
        assertThat(storedChanged.getClosePrice()).isEqualByComparingTo("1.07990"); // untouched
    }

    @Test
    void databaseConstraintViolationIsNotReportedAsDuplicate() {
        CandleService s = service("2026-12-07T10:00:00Z");
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of(bar(wall("2026-12-07T06:00"), false)));
        doThrow(new DataIntegrityViolationException("uq_candle_raw")).when(candles).flush();

        assertThatThrownBy(() -> s.ingestCandles(BROKER, SYMBOL, "H1", null, null, 500))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ── S2 contract checks ─────────────────────────────────────────────────

    @Test
    void preS2ResponseWithoutRawTimeIsRefused() {
        PythonCandleDto legacy = new PythonCandleDto(Instant.parse("2026-12-07T08:00:00Z"), new BigDecimal("1.1"),
                new BigDecimal("1.2"), new BigDecimal("1.0"), new BigDecimal("1.1"), 1L, null, 1, null, null, null);
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt())).thenReturn(List.of(legacy));

        assertThatThrownBy(() -> service("2026-12-07T10:00:00Z").ingestCandles(BROKER, SYMBOL, "H1", null, null, 500))
                .isInstanceOf(MarketDataException.class).hasMessageContaining("server_time_raw");
        verify(candles, never()).saveAll(any());
    }

    @Test
    void openTimeDisagreeingWithRawIsRefused() {
        long raw = wall("2026-12-07T06:00");
        PythonCandleDto bad = new PythonCandleDto(Instant.ofEpochSecond(raw - 7200), new BigDecimal("1.1"),
                new BigDecimal("1.2"), new BigDecimal("1.0"), new BigDecimal("1.1"), 1L, null, 1,
                raw, PythonCandleDto.TIME_BASIS_SERVER_WALL, false);
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt())).thenReturn(List.of(bad));

        assertThatThrownBy(() -> service("2026-12-07T10:00:00Z").ingestCandles(BROKER, SYMBOL, "H1", null, null, 500))
                .isInstanceOf(MarketDataException.class);
    }

    @Test
    void barOutsideTheRequestedRawWindowIsRefused() {
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt()))
                .thenReturn(List.of(bar(1_796_637_600L, false))); // == server_to (exclusive)

        assertThatThrownBy(() -> service("2026-12-07T10:00:00Z").ingestCandles(BROKER, SYMBOL, "H1",
                Instant.parse("2026-12-07T06:00:00Z"), Instant.parse("2026-12-07T08:00:00Z"), 500))
                .isInstanceOf(MarketDataException.class).hasMessageContaining("outside");
    }

    @Test
    void nonAscendingBarsAreRefused() {
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt())).thenReturn(List.of(
                bar(wall("2026-12-07T07:00"), false), bar(wall("2026-12-07T06:00"), false)));

        assertThatThrownBy(() -> service("2026-12-07T10:00:00Z").ingestCandles(BROKER, SYMBOL, "H1", null, null, 500))
                .isInstanceOf(MarketDataException.class).hasMessageContaining("ascending");
    }

    @Test
    void pythonOutageIsAnErrorNotAnEmptyResult() {
        when(client.getCandlesByServerTime(any(), any(), any(), any(), anyInt()))
                .thenThrow(new MarketDataException("Python service unavailable"));

        assertThatThrownBy(() -> service("2026-12-07T10:00:00Z").ingestCandles(BROKER, SYMBOL, "H1", null, null, 500))
                .isInstanceOf(MarketDataException.class);
    }

    // ── D12 window paging ──────────────────────────────────────────────────

    @Test
    void windowIngestionPagesForwardUntilTheWindowIsExhausted() {
        long start = wall("2026-12-01T00:00");
        List<PythonCandleDto> page1 = new ArrayList<>();
        for (int i = 0; i < CandleService.PAGE_SIZE; i++) page1.add(bar(start + 60L * i, false));
        long next = start + 60L * CandleService.PAGE_SIZE;
        List<PythonCandleDto> page2 = List.of(bar(next, false), bar(next + 60, false));
        long serverTo = next + 120;
        when(client.getCandlesByServerTime(SYMBOL, "M1", start, serverTo, CandleService.PAGE_SIZE)).thenReturn(page1);
        long secondCursor = page1.getLast().serverTimeRaw() + 1; // last raw + 1, forward
        when(client.getCandlesByServerTime(SYMBOL, "M1", secondCursor, serverTo, CandleService.PAGE_SIZE)).thenReturn(page2);

        IngestResult r = service("2026-12-07T00:00:00Z").ingestWindow(BROKER, SYMBOL, "M1",
                converter.toUtc(start), converter.toUtc(serverTo));

        assertThat(r.candlesFetched()).isEqualTo(CandleService.PAGE_SIZE + 2);
        assertThat(r.candlesPersisted()).isEqualTo(CandleService.PAGE_SIZE + 2);
        verify(client).getCandlesByServerTime(SYMBOL, "M1", secondCursor, serverTo, CandleService.PAGE_SIZE);
    }

    @Test
    void invalidRangesAreRejected() {
        CandleService s = service("2026-12-07T10:00:00Z");
        assertThatThrownBy(() -> s.ingestCandles(BROKER, SYMBOL, "H1", null, Instant.parse("2026-12-07T08:00:00Z"), 500))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> s.ingestCandles(BROKER, SYMBOL, "H1",
                Instant.parse("2026-12-07T08:00:00Z"), Instant.parse("2026-12-07T08:00:00Z"), 500))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
