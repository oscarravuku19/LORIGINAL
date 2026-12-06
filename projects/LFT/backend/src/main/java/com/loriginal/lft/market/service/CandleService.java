package com.loriginal.lft.market.service;

import com.loriginal.lft.market.dto.CandleResponse;
import com.loriginal.lft.market.dto.IngestResult;
import com.loriginal.lft.market.dto.PythonCandleDto;
import com.loriginal.lft.market.entity.BrokerInstrument;
import com.loriginal.lft.market.entity.Candle;
import com.loriginal.lft.market.entity.MarketDataSync;
import com.loriginal.lft.market.entity.Timeframe;
import com.loriginal.lft.market.repository.BrokerInstrumentRepository;
import com.loriginal.lft.market.repository.CandleRepository;
import com.loriginal.lft.market.repository.InstrumentRepository;
import com.loriginal.lft.market.repository.MarketDataSyncRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class CandleService {

    private static final Logger log = LoggerFactory.getLogger(CandleService.class);
    private static final int DEFAULT_LIMIT = 500;
    private static final int MAX_LIMIT = 5000;

    private final CandleRepository candleRepository;
    private final InstrumentRepository instrumentRepository;
    private final BrokerInstrumentRepository brokerInstrumentRepository;
    private final MarketDataSyncRepository syncRepository;
    private final MarketDataClient marketDataClient;
    private final CandleValidationService validationService;

    public CandleService(
            CandleRepository candleRepository,
            InstrumentRepository instrumentRepository,
            BrokerInstrumentRepository brokerInstrumentRepository,
            MarketDataSyncRepository syncRepository,
            MarketDataClient marketDataClient,
            CandleValidationService validationService
    ) {
        this.candleRepository = candleRepository;
        this.instrumentRepository = instrumentRepository;
        this.brokerInstrumentRepository = brokerInstrumentRepository;
        this.syncRepository = syncRepository;
        this.marketDataClient = marketDataClient;
        this.validationService = validationService;
    }

    // ── Query ─────────────────────────────────────────────────────────────────

    /**
     * Retrieve stored candles from the database.
     *
     * @param symbol    canonical symbol (e.g. "EURUSD")
     * @param timeframe timeframe label (e.g. "H1")
     * @param from      optional start time
     * @param to        optional end time (defaults to now)
     * @param limit     max candles (capped at {@value MAX_LIMIT})
     */
    @Transactional(readOnly = true)
    public List<CandleResponse> getCandles(
            String symbol, String timeframe, Instant from, Instant to, int limit) {

        Timeframe.fromLabel(timeframe); // throws IllegalArgumentException if unknown

        int effectiveLimit = Math.min(limit <= 0 ? DEFAULT_LIMIT : limit, MAX_LIMIT);

        var instrument = instrumentRepository.findBySymbol(symbol.toUpperCase())
                .orElseThrow(() -> new IllegalArgumentException("Unknown instrument: " + symbol));

        Instant effectiveTo = to != null ? to : Instant.now();
        PageRequest page = PageRequest.of(0, effectiveLimit);

        List<Candle> candles;
        if (from != null) {
            candles = candleRepository.findByInstrumentTimeframeAndRange(
                    instrument.getId(), timeframe.toUpperCase(), from, effectiveTo, page);
        } else {
            // No from: fetch most-recent N (newest first) then reverse to chronological
            List<Candle> newest = candleRepository.findLatestByInstrumentAndTimeframe(
                    instrument.getId(), timeframe.toUpperCase(), page);
            candles = newest.reversed();
        }

        return candles.stream().map(CandleResponse::from).toList();
    }

    // ── Ingestion ─────────────────────────────────────────────────────────────

    /**
     * Fetch candles from the Python service and persist them to the database.
     *
     * <p>Returns an {@link IngestResult} describing each pipeline stage so callers
     * can distinguish "Python returned nothing" from "validation rejected everything"
     * from "all candles were already stored".</p>
     *
     * @param brokerName   broker identifier (must have a broker_instruments row)
     * @param brokerSymbol broker-specific symbol (e.g. "EURUSD")
     * @param timeframe    timeframe label (e.g. "H1")
     * @param from         explicit start time, or null to resume from last stored candle
     * @param limit        max candles per batch (capped at {@value MAX_LIMIT})
     */
    @Transactional
    public IngestResult ingestCandles(
            String brokerName, String brokerSymbol, String timeframe,
            Instant from, int limit) {

        // Validate timeframe before hitting the database or Python
        Timeframe.fromLabel(timeframe);

        BrokerInstrument brokerInstrument =
                brokerInstrumentRepository.findByBrokerNameAndBrokerSymbol(brokerName, brokerSymbol)
                        .orElseThrow(() -> new IllegalArgumentException(
                                "No broker instrument mapping found for broker='" + brokerName
                                        + "' symbol='" + brokerSymbol + "'. "
                                        + "Call POST /api/v1/market/instruments/sync first."));

        // Resume from the last stored candle if no explicit start given
        Instant effectiveFrom = from;
        if (effectiveFrom == null) {
            effectiveFrom = candleRepository
                    .findLatestCandleTime(brokerInstrument.getId(), timeframe.toUpperCase())
                    .orElse(null);
            if (effectiveFrom != null) {
                log.debug("Resuming ingestion for {} {} from {}", brokerSymbol, timeframe, effectiveFrom);
            }
        }

        int effectiveLimit = Math.min(limit <= 0 ? DEFAULT_LIMIT : limit, MAX_LIMIT);

        // ── Step 1: Fetch from Python ─────────────────────────────────────────
        List<PythonCandleDto> raw = marketDataClient.getCandles(
                brokerSymbol, timeframe, effectiveFrom, null, effectiveLimit);

        if (raw.isEmpty()) {
            log.warn("Python service returned 0 candles for broker='{}' symbol='{}' timeframe='{}' from={}. "
                    + "Check MT5 connection and that the symbol is active on this broker.",
                    brokerName, brokerSymbol, timeframe, effectiveFrom);
            return new IngestResult(0, 0, 0,
                    "Python service returned 0 candles. Check MT5 connection.");
        }

        log.info("Received {} raw candles from Python for {} {} {}",
                raw.size(), brokerSymbol, timeframe, brokerName);

        // ── Step 2: Validate ──────────────────────────────────────────────────
        List<PythonCandleDto> valid = validationService.validate(raw, brokerSymbol, timeframe);

        if (valid.isEmpty()) {
            log.warn("All {} candles for {} {} {} failed OHLC validation — 0 persisted.",
                    raw.size(), brokerSymbol, timeframe, brokerName);
            return new IngestResult(raw.size(), 0, 0,
                    "All " + raw.size() + " candles failed validation. Check logs for details.");
        }

        // ── Step 3: Persist ───────────────────────────────────────────────────
        int persisted = 0;
        int duplicates = 0;

        for (PythonCandleDto dto : valid) {
            if (candleRepository.existsByBrokerInstrumentIdAndTimeframeAndOpenTime(
                    brokerInstrument.getId(), timeframe.toUpperCase(), dto.openTime())) {
                duplicates++;
                continue;
            }

            Candle candle = new Candle();
            candle.setId(UUID.randomUUID());
            candle.setInstrument(brokerInstrument.getInstrument());
            candle.setBrokerInstrument(brokerInstrument);
            candle.setTimeframe(timeframe.toUpperCase());
            candle.setOpenTime(dto.openTime());
            candle.setOpenPrice(dto.open());
            candle.setHighPrice(dto.high());
            candle.setLowPrice(dto.low());
            candle.setClosePrice(dto.close());
            candle.setTickVolume(dto.tickVolume());
            candle.setRealVolume(dto.realVolume());
            candle.setSpread(dto.spread());
            candle.setCreatedAt(Instant.now());

            try {
                candleRepository.save(candle);
                persisted++;
            } catch (DataIntegrityViolationException e) {
                // Concurrent duplicate insert — ignore safely
                duplicates++;
                log.debug("Concurrent duplicate skipped: {} {} {}", brokerSymbol, timeframe, dto.openTime());
            }
        }

        if (duplicates > 0) {
            log.debug("Skipped {} duplicate candles for {} {} {}",
                    duplicates, brokerSymbol, timeframe, brokerName);
        }

        updateSyncRecord(brokerInstrument, timeframe, persisted);

        log.info("Ingestion complete — broker={} symbol={} timeframe={}: "
                + "fetched={} valid={} persisted={} duplicates={}",
                brokerName, brokerSymbol, timeframe,
                raw.size(), valid.size(), persisted, duplicates);

        String message = persisted > 0
                ? persisted + " new candles persisted."
                : "No new candles — " + duplicates + " already stored.";

        return new IngestResult(raw.size(), valid.size(), persisted, message);
    }

    // ── Internal ──────────────────────────────────────────────────────────────

    private void updateSyncRecord(BrokerInstrument bi, String timeframe, int candlesSynced) {
        Instant now = Instant.now();
        MarketDataSync sync = syncRepository
                .findByBrokerInstrumentIdAndTimeframe(bi.getId(), timeframe.toUpperCase())
                .orElseGet(() -> {
                    MarketDataSync s = new MarketDataSync();
                    s.setId(UUID.randomUUID());
                    s.setBrokerInstrument(bi);
                    s.setTimeframe(timeframe.toUpperCase());
                    s.setCreatedAt(now);
                    s.setUpdatedAt(now);
                    return s;
                });

        sync.setLastSyncedAt(now);
        sync.setUpdatedAt(now);
        sync.setCandlesSynced(sync.getCandlesSynced() + candlesSynced);

        candleRepository.findLatestCandleTime(bi.getId(), timeframe.toUpperCase())
                .ifPresent(sync::setLastCandleTime);

        syncRepository.save(sync);
    }
}
