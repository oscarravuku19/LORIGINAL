package com.loriginal.lft.backtest;

import com.loriginal.lft.market.dto.PythonCandleDto;
import com.loriginal.lft.market.dto.PythonHistoricalSpreadDto;
import com.loriginal.lft.market.dto.PythonMt5StatusDto;
import com.loriginal.lft.market.service.MarketDataClient;
import com.loriginal.lft.market.service.MarketDataException;
import com.loriginal.lft.market.time.BrokerTimeConverter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Paging, validation and conversion against a mocked market-data client (SYNTHETIC candles, no network). */
class MarketDataHistoricalBarSourceTest {

    private static final Clock NOW = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private final MarketDataClient client = mock(MarketDataClient.class);
    private final BrokerTimeConverter converter = BrokerTimeConverter.metaQuotesDemo();
    private final MarketDataHistoricalBarSource source = new MarketDataHistoricalBarSource(client, converter, NOW);

    @BeforeEach
    void connectedMetaQuotesServerIsTheDefaultFixture() {
        when(client.getMt5Status()).thenReturn(Optional.of(
                new PythonMt5StatusDto(true, "connected", "MetaQuotes-Demo", null)));
    }

    private static PythonCandleDto candle(long raw, Integer spread, Boolean current) {
        return new PythonCandleDto(Instant.ofEpochSecond(raw), new BigDecimal("1.1000"), new BigDecimal("1.1010"), new BigDecimal("1.0990"),
                new BigDecimal("1.1005"), 10L, null, spread, raw, PythonCandleDto.TIME_BASIS_SERVER_WALL, current);
    }

    private static PythonCandleDto withBasis(long raw, String basis) {
        return new PythonCandleDto(Instant.ofEpochSecond(raw), new BigDecimal("1.1000"), new BigDecimal("1.1010"), new BigDecimal("1.0990"),
                new BigDecimal("1.1005"), 10L, null, 5, raw, basis, false);
    }


    @Test
    void usesConnectedExnessUtcRuleForBacktestBoundsAndBars() {
        when(client.getMt5Status()).thenReturn(Optional.of(
                new PythonMt5StatusDto(true, "connected", "Exness-MT5Trial10", null)));
        Instant from = Instant.parse("2025-01-06T00:00:00Z");
        Instant to = from.plusSeconds(3600);
        long raw = from.getEpochSecond();
        when(client.getCandlesByServerTime("EURUSDm", "H1", raw, to.getEpochSecond(), 5000))
                .thenReturn(List.of(candle(raw, 7, false)));
        when(client.getHistoricalSpreads("EURUSDm", "H1", raw, to.getEpochSecond()))
                .thenReturn(List.of());

        HistoricalSeries series = source.load("EURUSDm", "H1", from, to);

        assertThat(series.bars()).hasSize(1);
        assertThat(series.bars().getFirst().openTimeUtc()).isEqualTo(from);
        verify(client).getCandlesByServerTime("EURUSDm", "H1", raw, to.getEpochSecond(), 5000);
        verify(client).getHistoricalSpreads("EURUSDm", "H1", raw, to.getEpochSecond());
    }

    @Test
    void refusesBacktestWhenMt5StatusIsUnavailableOrDisconnected() {
        when(client.getMt5Status()).thenReturn(Optional.empty());
        assertThatThrownBy(() -> source.load("EURUSD", "H1",
                Instant.parse("2025-01-06T00:00:00Z"), Instant.parse("2025-01-07T00:00:00Z")))
                .isInstanceOf(BacktestDataException.class)
                .hasMessageContaining("status is unavailable or disconnected");
    }

    @Test
    void pagesForwardWithRawBoundsDropsTheCurrentBarAndConvertsToUtc() {
        Instant from = Instant.parse("2025-01-06T00:00:00Z");
        Instant to = Instant.parse("2025-01-20T00:00:00Z");
        long serverFrom = from.getEpochSecond() + 7200;                               // winter: server = UTC + 2
        long serverTo = converter.toServerWallSeconds(to);
        // M1 bars: 5000 + 3 minutes stay inside one week, so no DST transition is involved
        List<PythonCandleDto> page1 = new ArrayList<>();
        for (int i = 0; i < MarketDataHistoricalBarSource.PAGE_SIZE; i++) page1.add(candle(serverFrom + 60L * i, 12, false));
        long lastRaw = serverFrom + 60L * (MarketDataHistoricalBarSource.PAGE_SIZE - 1);
        List<PythonCandleDto> page2 = List.of(candle(lastRaw + 60, 8, false), candle(lastRaw + 120, null, false),
                candle(lastRaw + 180, 9, true));
        when(client.getCandlesByServerTime("EURUSD", "M1", serverFrom, serverTo, 5000)).thenReturn(page1);
        when(client.getCandlesByServerTime("EURUSD", "M1", lastRaw + 1, serverTo, 5000)).thenReturn(page2);

        HistoricalSeries s = source.load("EURUSD", "M1", from, to);

        assertThat(s.pages()).isEqualTo(2);
        assertThat(s.bars()).hasSize(5002);
        assertThat(s.droppedNotClosed()).isEqualTo(1);                                // MT5's current bar
        assertThat(s.bars().getFirst().openTimeUtc()).isEqualTo(from);                // raw - 2 h = UTC
        assertThat(s.bars().getFirst().closeTimeUtc()).isEqualTo(from.plusSeconds(60));
        assertThat(s.bars().getFirst().serverTimeRaw()).isEqualTo(serverFrom);
        assertThat(s.spreadPoints().getFirst()).isEqualTo(12);
        assertThat(s.spreadPoints().get(5000)).isEqualTo(8);
        assertThat(s.spreadPoints().get(5001)).isNull();
        verify(client, times(2)).getCandlesByServerTime(eq("EURUSD"), eq("M1"), anyLong(), anyLong(), anyInt());
    }

    @Test
    void barsNotClosedBeforeTheRequestedEndAreDropped() {
        Instant from = Instant.parse("2025-01-06T00:00:00Z");
        Instant to = Instant.parse("2025-01-06T02:00:00Z");                            // two H1 bars fit
        long serverFrom = from.getEpochSecond() + 7200;
        when(client.getCandlesByServerTime(eq("EURUSD"), eq("H1"), anyLong(), anyLong(), anyInt())).thenReturn(List.of(
                candle(serverFrom, 5, false), candle(serverFrom + 3600, 5, false), candle(serverFrom + 7200, 5, false)));
        HistoricalSeries s = source.load("EURUSD", "H1", from, to);
        assertThat(s.bars()).hasSize(2);
        assertThat(s.bars().getLast().closeTimeUtc()).isEqualTo(to);
        assertThat(s.droppedNotClosed()).isEqualTo(0);                                  // raw >= server_to is filtered, not "dropped"
    }

    @Test
    void barNotClosedYetAccordingToTheClockIsDropped() {
        MarketDataHistoricalBarSource nowSource = new MarketDataHistoricalBarSource(client, converter,
                Clock.fixed(Instant.parse("2025-01-06T01:30:00Z"), ZoneOffset.UTC));
        Instant from = Instant.parse("2025-01-06T00:00:00Z");
        long serverFrom = from.getEpochSecond() + 7200;
        when(client.getCandlesByServerTime(eq("EURUSD"), eq("H1"), anyLong(), anyLong(), anyInt())).thenReturn(List.of(
                candle(serverFrom, 5, false), candle(serverFrom + 3600, 5, null)));
        HistoricalSeries s = nowSource.load("EURUSD", "H1", from, Instant.parse("2025-01-07T00:00:00Z"));
        assertThat(s.bars()).hasSize(1);                                                // 01:00-02:00 bar is still forming at 01:30
        assertThat(s.droppedNotClosed()).isEqualTo(1);
    }

    @Test
    void unexpectedTimeBasisAbortsWithTheExactReason() {
        long raw = Instant.parse("2025-01-06T02:00:00Z").getEpochSecond();
        when(client.getCandlesByServerTime(eq("EURUSD"), eq("H1"), anyLong(), anyLong(), anyInt())).thenReturn(List.of(withBasis(raw, "UTC")));
        assertThatThrownBy(() -> source.load("EURUSD", "H1", Instant.parse("2025-01-06T00:00:00Z"), Instant.parse("2025-01-07T00:00:00Z")))
                .isInstanceOf(BacktestDataException.class)
                .hasMessageContaining("invalid bar for EURUSD H1")
                .hasMessageContaining("time_basis");
    }

    @Test
    void misalignedOrDescendingBarsAbort() {
        long raw = Instant.parse("2025-01-06T02:00:00Z").getEpochSecond();
        when(client.getCandlesByServerTime(eq("EURUSD"), eq("H1"), anyLong(), anyLong(), anyInt()))
                .thenReturn(List.of(candle(raw, 5, false), candle(raw - 3600, 5, false)));
        assertThatThrownBy(() -> source.load("EURUSD", "H1", Instant.parse("2025-01-06T00:00:00Z"), Instant.parse("2025-01-07T00:00:00Z")))
                .isInstanceOf(BacktestDataException.class).hasMessageContaining("not strictly ascending");
        when(client.getCandlesByServerTime(eq("EURUSD"), eq("H1"), anyLong(), anyLong(), anyInt())).thenReturn(List.of(candle(raw + 60, 5, false)));
        assertThatThrownBy(() -> source.load("EURUSD", "H1", Instant.parse("2025-01-06T00:00:00Z"), Instant.parse("2025-01-07T00:00:00Z")))
                .isInstanceOf(BacktestDataException.class).hasMessageContaining("not aligned");
    }

    @Test
    void barInsideTheDstGapAbortsTheRun() {
        // Europe/Athens spring-forward 2025-03-30: server wall clock 03:00-04:00 does not exist
        long raw = Instant.parse("2025-03-30T03:00:00Z").getEpochSecond();             // wall clock encoded as epoch seconds
        when(client.getCandlesByServerTime(eq("EURUSD"), eq("H1"), anyLong(), anyLong(), anyInt())).thenReturn(List.of(candle(raw, 5, false)));
        assertThatThrownBy(() -> source.load("EURUSD", "H1", Instant.parse("2025-03-29T22:00:00Z"), Instant.parse("2025-03-30T06:00:00Z")))
                .isInstanceOf(BacktestDataException.class)
                .hasMessageContaining("DST conversion refused")
                .hasMessageContaining("GAP");
    }

    @Test
    void barInsideTheDstOverlapAbortsTheRun() {
        // 2025-10-26: server wall clock 03:00-04:00 happens twice
        long raw = Instant.parse("2025-10-26T03:00:00Z").getEpochSecond();
        when(client.getCandlesByServerTime(eq("EURUSD"), eq("H1"), anyLong(), anyLong(), anyInt())).thenReturn(List.of(candle(raw, 5, false)));
        assertThatThrownBy(() -> source.load("EURUSD", "H1", Instant.parse("2025-10-25T22:00:00Z"), Instant.parse("2025-10-26T06:00:00Z")))
                .isInstanceOf(BacktestDataException.class).hasMessageContaining("OVERLAP");
    }

    @Test
    void serviceErrorAbortsInsteadOfLookingLikeNoData() {
        when(client.getCandlesByServerTime(eq("EURUSD"), eq("H1"), anyLong(), anyLong(), anyInt()))
                .thenThrow(new MarketDataException("Python service unavailable", new RuntimeException("connection refused")));
        assertThatThrownBy(() -> source.load("EURUSD", "H1", Instant.parse("2025-01-06T00:00:00Z"), Instant.parse("2025-01-07T00:00:00Z")))
                .isInstanceOf(BacktestDataException.class).hasMessageContaining("market-data service error");
    }


    @Test
    void attachesFirstTickTimestampAndSpreadWithoutTreatingItAsBarOpen() {
        Instant from = Instant.parse("2025-01-06T00:00:00Z");
        Instant to = from.plusSeconds(3600);
        long serverFrom = converter.toServerWallSeconds(from);
        long firstTickMillis = (serverFrom + 17) * 1000L + 237L;
        when(client.getCandlesByServerTime(eq("EURUSD"), eq("H1"), anyLong(), anyLong(), anyInt()))
                .thenReturn(List.of(candle(serverFrom, 8, false)));
        when(client.getHistoricalSpreads("EURUSD", "H1", serverFrom, converter.toServerWallSeconds(to)))
                .thenReturn(List.of(new PythonHistoricalSpreadDto("EURUSD", "H1", serverFrom, firstTickMillis,
                        9, "0.00001", 5, 20L, "MT5.copy_ticks_range")));

        HistoricalSeries series = source.load("EURUSD", "H1", from, to);

        assertThat(series.firstTickTimeUtc()).hasSize(1);
        assertThat(series.firstTickTimeUtc().getFirst()).isEqualTo(from.plusSeconds(17).plusMillis(237));
        assertThat(series.firstTickTimeUtc().getFirst()).isAfter(series.bars().getFirst().openTimeUtc());
        assertThat(series.firstTickSpreadPoints()).containsExactly(9);
    }

    @Test
    void leavesFirstTickObservationMissingWhenNoStoredTickAggregateExists() {
        Instant from = Instant.parse("2025-01-06T00:00:00Z");
        Instant to = from.plusSeconds(3600);
        long serverFrom = converter.toServerWallSeconds(from);
        when(client.getCandlesByServerTime(eq("EURUSD"), eq("H1"), anyLong(), anyLong(), anyInt()))
                .thenReturn(List.of(candle(serverFrom, 8, false)));
        when(client.getHistoricalSpreads("EURUSD", "H1", serverFrom, converter.toServerWallSeconds(to)))
                .thenReturn(List.of());

        HistoricalSeries series = source.load("EURUSD", "H1", from, to);

        assertThat(series.firstTickTimeUtc()).containsExactly((Instant) null);
        assertThat(series.firstTickSpreadPoints()).containsExactly((Integer) null);
    }

    @Test
    void unsupportedTimeframeAndEmptyWindowAreRejected() {
        assertThatThrownBy(() -> source.load("EURUSD", "H2", Instant.parse("2025-01-06T00:00:00Z"), Instant.parse("2025-01-07T00:00:00Z")))
                .isInstanceOf(BacktestDataException.class).hasMessageContaining("not supported");
        assertThatThrownBy(() -> source.load("EURUSD", "H1", Instant.parse("2025-01-07T00:00:00Z"), Instant.parse("2025-01-07T00:00:00Z")))
                .isInstanceOf(BacktestDataException.class).hasMessageContaining("empty window");
    }

    @Test
    void emptyAnswerGivesAnEmptySeries() {
        when(client.getCandlesByServerTime(eq("NOPE"), eq("H1"), anyLong(), anyLong(), anyInt())).thenReturn(List.of());
        HistoricalSeries s = source.load("NOPE", "H1", Instant.parse("2025-01-06T00:00:00Z"), Instant.parse("2025-01-07T00:00:00Z"));
        assertThat(s.bars()).isEmpty();
    }
}
