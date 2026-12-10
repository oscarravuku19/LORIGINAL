package com.loriginal.lft.market.service;

import com.loriginal.lft.market.dto.CandleResponse;
import com.loriginal.lft.market.dto.CandleSourceResponse;
import com.loriginal.lft.market.entity.Candle;
import com.loriginal.lft.market.entity.BrokerInstrument;
import com.loriginal.lft.market.entity.Instrument;
import com.loriginal.lft.market.entity.TimeStatus;
import com.loriginal.lft.market.repository.BrokerInstrumentRepository;
import com.loriginal.lft.market.repository.CandleRepository;
import com.loriginal.lft.market.repository.InstrumentRepository;
import com.loriginal.lft.market.repository.MarketDataSyncRepository;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** C8 and legacy protection on the Java read API (GET /api/v1/market/candles/{symbol}). */
class CandleServiceQueryTest {

    private CandleRepository candles;
    private CandleService service;
    private Instrument inst;
    private BrokerInstrument brokerInstrument;
    private BrokerInstrumentRepository brokerInstruments;

    @BeforeEach
    void setUp() {
        candles = mock(CandleRepository.class);
        InstrumentRepository instruments = mock(InstrumentRepository.class);
        inst = new Instrument();
        inst.setId(UUID.randomUUID());
        inst.setSymbol("EURUSD");

        when(instruments.findBySymbol("EURUSD")).thenReturn(Optional.of(inst));
        brokerInstrument = new BrokerInstrument();
        brokerInstrument.setId(UUID.randomUUID());
        brokerInstrument.setInstrument(inst);
        brokerInstrument.setBrokerName("MyBroker");
        brokerInstrument.setBrokerSymbol("EURUSD");
        brokerInstruments = mock(BrokerInstrumentRepository.class);
        when(brokerInstruments.findByInstrumentIdAndActiveTrue(inst.getId()))
                .thenReturn(List.of(brokerInstrument));
        Clock clock = Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC);
        service = new CandleService(candles, instruments, brokerInstruments,
                mock(MarketDataSyncRepository.class), mock(MarketDataClient.class),
                new CandleValidationService(clock), BrokerTimeConverter.metaQuotesDemo(), clock);
    }

    private Candle candle(String openTime, long raw, TimeStatus status) {
        Candle c = new Candle();
        c.setId(UUID.randomUUID());
        c.setInstrument(inst);
        c.setTimeframe("H1");
        c.setOpenTime(Instant.parse(openTime));
        c.setServerTimeRaw(raw);
        c.setTimeStatus(status);
        c.setTzRuleId(status == TimeStatus.UTC_CONVERTED ? "MQDEMO-EET-EU-v1" : null);
        c.setOpenPrice(BigDecimal.ONE);
        c.setHighPrice(BigDecimal.ONE);
        c.setLowPrice(BigDecimal.ONE);
        c.setClosePrice(BigDecimal.ONE);
        return c;
    }

    private void legacy(boolean present) {
        when(candles.existsByBrokerInstrumentIdAndTimeframeAndTimeStatus(brokerInstrument.getId(), "H1", TimeStatus.LEGACY_SERVER_WALL))
                .thenReturn(present);
    }

    @Test
    void latestCandlesOfALegacySeriesAreStillReturnedAndFlagged() {
        legacy(true);
        when(candles.findLatestByBrokerInstrumentAndTimeframe(eq(brokerInstrument.getId()), eq("H1"), any()))
                .thenReturn(new ArrayList<>(List.of(candle("2026-12-04T23:00:00Z", 1_796_425_200L, TimeStatus.LEGACY_SERVER_WALL))));

        List<CandleResponse> r = service.getCandles("EURUSD", "H1", null, null, 500);

        assertThat(r).singleElement().satisfies(c -> {
            assertThat(c.openTime()).isEqualTo(Instant.parse("2026-12-04T23:00:00Z")); // unchanged
            assertThat(c.serverTimeRaw()).isEqualTo(1_796_425_200L);
            assertThat(c.timeStatus()).isEqualTo(TimeStatus.LEGACY_SERVER_WALL);
        });
    }

    @Test
    void utcFiltersOnALegacySeriesAreRefused() {
        legacy(true);
        assertThatThrownBy(() -> service.getCandles("EURUSD", "H1", Instant.parse("2026-12-01T00:00:00Z"), null, 500))
                .isInstanceOf(LegacyTimeSeriesException.class);
        assertThatThrownBy(() -> service.getCandles("EURUSD", "H1", null, Instant.parse("2026-12-01T00:00:00Z"), 500))
                .isInstanceOf(LegacyTimeSeriesException.class);
    }

    @Test
    void utcFiltersOnAConvertedSeriesUseOpenTimeDirectly() {
        legacy(false);
        Instant from = Instant.parse("2026-12-07T06:00:00Z");
        Instant to = Instant.parse("2026-12-07T08:00:00Z");
        when(candles.findByBrokerInstrumentTimeframeAndRange(eq(brokerInstrument.getId()), eq("H1"), eq(from), eq(to), any()))
                .thenReturn(List.of(candle("2026-12-07T06:00:00Z", 1_796_630_400L, TimeStatus.UTC_CONVERTED)));

        assertThat(service.getCandles("EURUSD", "H1", from, to, 500)).singleElement()
                .satisfies(c -> assertThat(c.timeStatus()).isEqualTo(TimeStatus.UTC_CONVERTED));
    }

    @Test
    void multiplePopulatedBrokerSourcesRequireAnExplicitSelection() {
        BrokerInstrument exness = new BrokerInstrument();
        exness.setId(UUID.randomUUID());
        exness.setInstrument(inst);
        exness.setBrokerName("MyBroker");
        exness.setBrokerSymbol("EURUSDm");
        when(brokerInstruments.findByInstrumentIdAndActiveTrue(inst.getId()))
                .thenReturn(List.of(brokerInstrument, exness));
        when(candles.countByBrokerInstrumentIdAndTimeframe(brokerInstrument.getId(), "H1")).thenReturn(5935L);
        when(candles.countByBrokerInstrumentIdAndTimeframe(exness.getId(), "H1")).thenReturn(1L);

        assertThatThrownBy(() -> service.getCandles("EURUSD", "H1", null, null, 500))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Specify both brokerName and brokerSymbol");

        when(brokerInstruments.findByBrokerNameAndBrokerSymbol("MyBroker", "EURUSDm"))
                .thenReturn(Optional.of(exness));
        when(candles.findLatestByBrokerInstrumentAndTimeframe(eq(exness.getId()), eq("H1"), any()))
                .thenReturn(new ArrayList<>(List.of(candle("2026-12-07T06:00:00Z", 1_796_630_400L, TimeStatus.UTC_CONVERTED))));

        assertThat(service.getCandles("EURUSD", "H1", "MyBroker", "EURUSDm", null, null, 500))
                .singleElement()
                .satisfies(row -> assertThat(row.timeStatus()).isEqualTo(TimeStatus.UTC_CONVERTED));
    }

    @Test
    void aMixedResultIsNeverReturned() {
        legacy(false);
        when(candles.findLatestByBrokerInstrumentAndTimeframe(eq(brokerInstrument.getId()), eq("H1"), any())).thenReturn(new ArrayList<>(List.of(
                candle("2026-12-07T06:00:00Z", 1_796_630_400L, TimeStatus.UTC_CONVERTED),
                candle("2026-12-04T23:00:00Z", 1_796_425_200L, TimeStatus.LEGACY_SERVER_WALL))));

        assertThatThrownBy(() -> service.getCandles("EURUSD", "H1", null, null, 500))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("mixed");
    }

    @Test
    void storedSourceLookupReportsOnlyBrokerSeriesWithCandles() {
        CandleSourceResponse source = new CandleSourceResponse(
                brokerInstrument.getId(), "MyBroker", "EURUSDm", true, 5935L,
                Instant.parse("2026-12-10T08:00:00Z"));
        when(candles.findStoredSources(inst.getId(), "H1")).thenReturn(List.of(source));

        assertThat(service.getStoredSources("EURUSD", "H1"))
                .containsExactly(source);
    }

    @Test
    void storedSourceLookupNormalizesTimeframeAndRejectsUnknownInstrument() {
        when(candles.findStoredSources(inst.getId(), "H1")).thenReturn(List.of());

        assertThat(service.getStoredSources("eurusd", "h1")).isEmpty();
        assertThatThrownBy(() -> service.getStoredSources("UNKNOWN", "H1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unknown instrument");
    }
}
