package com.loriginal.lft.analytics.service;

import com.loriginal.lft.analytics.dto.AnalysisRequest;
import com.loriginal.lft.analytics.dto.FairValueGapResponse;
import com.loriginal.lft.analytics.dto.LiquidityZoneResponse;
import com.loriginal.lft.analytics.entity.LiquidityZone;
import com.loriginal.lft.analytics.repository.LiquidityZoneRepository;
import com.loriginal.lft.analytics.entity.FairValueGap;
import com.loriginal.lft.analytics.repository.FairValueGapRepository;
import com.loriginal.lft.analytics.dto.AnalysisResponse;
import com.loriginal.lft.analytics.dto.IndicatorResultResponse;
import com.loriginal.lft.analytics.dto.MarketClassificationResponse;
import com.loriginal.lft.analytics.dto.PythonAnalysisRequest;
import com.loriginal.lft.analytics.dto.PythonAnalysisResponse;
import com.loriginal.lft.analytics.dto.PythonOhlcvBar;
import com.loriginal.lft.analytics.dto.SupportResistanceLevelResponse;
import com.loriginal.lft.analytics.dto.SwingPointResponse;
import com.loriginal.lft.analytics.dto.StructureEventResponse;
import com.loriginal.lft.analytics.entity.IndicatorResult;
import com.loriginal.lft.analytics.entity.MarketClassification;
import com.loriginal.lft.analytics.entity.SupportResistanceLevel;
import com.loriginal.lft.analytics.entity.SwingPoint;
import com.loriginal.lft.analytics.entity.StructureEvent;
import com.loriginal.lft.analytics.repository.IndicatorResultRepository;
import com.loriginal.lft.analytics.repository.MarketClassificationRepository;
import com.loriginal.lft.analytics.repository.SupportResistanceLevelRepository;
import com.loriginal.lft.analytics.repository.SwingPointRepository;
import com.loriginal.lft.analytics.repository.StructureEventRepository;
import com.loriginal.lft.market.entity.Instrument;
import com.loriginal.lft.market.entity.TimeStatus;
import com.loriginal.lft.market.entity.Timeframe;
import com.loriginal.lft.market.service.LegacyTimeSeriesException;
import com.loriginal.lft.market.repository.CandleRepository;
import com.loriginal.lft.market.repository.InstrumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Orchestrates market analysis:
 * <ol>
 *   <li>Loads stored candles from {@code market.candles}.</li>
 *   <li>Sends them to the Python service for indicator computation.</li>
 *   <li>Persists results in the {@code analytics} schema.</li>
 * </ol>
 *
 * <p>Calculations are deterministic — re-running analysis on the same candle
 * window with the same parameters produces identical results.
 * Duplicate results are skipped (upsert-style via existence check).</p>
 *
 * <p>This service must never submit orders or bypass the future risk gateway.</p>
 */
@Service
public class AnalysisService {

    private static final Logger log = LoggerFactory.getLogger(AnalysisService.class);

    private static final int DEFAULT_LIMIT    = 500;
    private static final int MAX_LIMIT        = 5000;
    private static final List<Integer> DEFAULT_EMA_PERIODS = List.of(20, 50, 200);
    private static final int DEFAULT_RSI      = 14;
    private static final int DEFAULT_ATR      = 14;
    private static final int DEFAULT_ADX      = 14;
    private static final int DEFAULT_LOOKBACK = 5;

    private final InstrumentRepository           instrumentRepository;
    private final CandleRepository               candleRepository;
    private final IndicatorResultRepository      indicatorRepository;
    private final MarketClassificationRepository classificationRepository;
    private final SwingPointRepository           swingRepository;
    private final SupportResistanceLevelRepository srRepository;
    private final StructureEventRepository structureEventRepository;
    private final FairValueGapRepository fairValueGapRepository;
    private final LiquidityZoneRepository liquidityZoneRepository;
    private final AnalyticsClient                analyticsClient;

    public AnalysisService(
            InstrumentRepository instrumentRepository,
            CandleRepository candleRepository,
            IndicatorResultRepository indicatorRepository,
            MarketClassificationRepository classificationRepository,
            SwingPointRepository swingRepository,
            SupportResistanceLevelRepository srRepository,
            StructureEventRepository structureEventRepository,
            FairValueGapRepository fairValueGapRepository,
            LiquidityZoneRepository liquidityZoneRepository,
            AnalyticsClient analyticsClient
    ) {
        this.instrumentRepository    = instrumentRepository;
        this.candleRepository        = candleRepository;
        this.indicatorRepository     = indicatorRepository;
        this.classificationRepository = classificationRepository;
        this.swingRepository         = swingRepository;
        this.srRepository            = srRepository;
        this.structureEventRepository = structureEventRepository;
        this.fairValueGapRepository = fairValueGapRepository;
        this.liquidityZoneRepository = liquidityZoneRepository;
        this.analyticsClient         = analyticsClient;
    }

    // ── Compute & persist ──────────────────────────────────────────────────────

    /**
     * Run analysis on the requested candle window and persist the results.
     * Returns a summary of what was computed and stored.
     */
    @Transactional
    public AnalysisResponse computeAndPersist(AnalysisRequest request) {
        Timeframe.fromLabel(request.timeframe());

        Instrument instrument = instrumentRepository.findBySymbol(request.symbol().toUpperCase())
                .orElseThrow(() -> new IllegalArgumentException(
                        "Unknown instrument: " + request.symbol()));

        // C8 (S4): from/to are true UTC; on a legacy wall-clock series they would select the wrong bars.
        if ((request.from() != null || request.to() != null)
                && candleRepository.existsByInstrumentIdAndTimeframeAndTimeStatus(
                        instrument.getId(), request.timeframe().toUpperCase(), TimeStatus.LEGACY_SERVER_WALL)) {
            throw new LegacyTimeSeriesException(instrument.getSymbol() + " " + request.timeframe().toUpperCase()
                    + " is stored in legacy broker server wall-clock time; UTC from/to analysis windows are"
                    + " unavailable until the S5 correction.");
        }

        int limit = resolveLimit(request.limit());
        Instant to = request.to() != null ? request.to() : Instant.now();
        PageRequest page = PageRequest.of(0, limit);

        // Load candles from DB — same source of truth used by all other services
        var candles = request.from() != null
                ? candleRepository.findByInstrumentTimeframeAndRange(
                        instrument.getId(), request.timeframe().toUpperCase(),
                        request.from(), to, page)
                : candleRepository.findLatestByInstrumentAndTimeframe(
                        instrument.getId(), request.timeframe().toUpperCase(), page)
                        .reversed();

        if (candles.isEmpty()) {
            throw new IllegalStateException(
                    "No candles found for " + request.symbol() + " " + request.timeframe()
                    + ". Run a backfill first.");
        }

        // Build the Python request
        List<PythonOhlcvBar> bars = candles.stream()
                .map(c -> new PythonOhlcvBar(
                        c.getOpenTime(),
                        c.getOpenPrice(), c.getHighPrice(),
                        c.getLowPrice(), c.getClosePrice(),
                        c.getTickVolume()))
                .toList();

        PythonAnalysisRequest pythonReq = new PythonAnalysisRequest(
                instrument.getSymbol(),
                request.timeframe().toUpperCase(),
                bars,
                request.emaPeriods()   != null ? request.emaPeriods()   : DEFAULT_EMA_PERIODS,
                request.rsiPeriod()    != null ? request.rsiPeriod()     : DEFAULT_RSI,
                request.atrPeriod()    != null ? request.atrPeriod()     : DEFAULT_ATR,
                request.adxPeriod()    != null ? request.adxPeriod()     : DEFAULT_ADX,
                request.swingLookback()!= null ? request.swingLookback() : DEFAULT_LOOKBACK
        );

        PythonAnalysisResponse pythonResult = analyticsClient.computeAnalysis(pythonReq)
                .orElseThrow(() -> new IllegalStateException(
                        "Python analysis service is not running or unreachable at "
                        + "lft.market-data-service.url. Start the Python service and retry."));

        log.info("Analysis received from Python for {} {}: {} indicators, {} classifications, "
                + "{} swings, {} SR levels, {} structure events, {} FVG zones, {} liquidity zones",
                instrument.getSymbol(), request.timeframe(),
                pythonResult.indicators().size(),
                pythonResult.classifications().size(),
                pythonResult.swingPoints().size(),
                pythonResult.srLevels().size(),
                pythonResult.structureEvents() != null ? pythonResult.structureEvents().size() : 0,
                pythonResult.fvgZones() != null ? pythonResult.fvgZones().size() : 0,
                pythonResult.liquidityZones() != null ? pythonResult.liquidityZones().size() : 0);

        if (pythonResult.insufficientDataWarnings() != null
                && !pythonResult.insufficientDataWarnings().isEmpty()) {
            pythonResult.insufficientDataWarnings().forEach(w ->
                    log.warn("Analysis data warning for {} {}: {}",
                            instrument.getSymbol(), request.timeframe(), w));
        }

        // Persist results
        int indicators      = persistIndicators(instrument, request.timeframe().toUpperCase(), pythonResult);
        int classifications = persistClassifications(instrument, request.timeframe().toUpperCase(), pythonResult);
        int swings          = persistSwings(instrument, request.timeframe().toUpperCase(), pythonResult);
        int srLevels        = persistSrLevels(instrument, request.timeframe().toUpperCase(), pythonResult);
        int structureEvents = persistStructureEvents(instrument, request.timeframe().toUpperCase(), pythonResult);
        int fvgZones = persistFairValueGaps(instrument, request.timeframe().toUpperCase(), pythonResult);
        int liquidityZones = persistLiquidityZones(instrument, request.timeframe().toUpperCase(), pythonResult);

        log.info("Analysis persisted for {} {}: {} indicators, {} classifications, {} swings, "
                + "{} SR levels, {} structure events, {} FVG zones, {} liquidity zones",
                instrument.getSymbol(), request.timeframe(),
                indicators, classifications, swings, srLevels, structureEvents, fvgZones, liquidityZones);

        return new AnalysisResponse(
                instrument.getSymbol(),
                request.timeframe().toUpperCase(),
                pythonResult.barsAnalysed(),
                indicators, classifications, swings, srLevels, structureEvents, fvgZones, liquidityZones,
                pythonResult.insufficientDataWarnings() != null
                        ? pythonResult.insufficientDataWarnings()
                        : List.of()
        );
    }

    // ── Query ──────────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<IndicatorResultResponse> getIndicators(
            String symbol, String timeframe, String indicatorName,
            int period, Instant from, Instant to) {

        Instrument instrument = requireInstrument(symbol);
        Instant effectiveTo = to != null ? to : Instant.now();
        Instant effectiveFrom = from != null ? from : Instant.EPOCH;

        return indicatorRepository.findByRange(
                instrument.getId(), timeframe.toUpperCase(),
                indicatorName.toUpperCase(), period, effectiveFrom, effectiveTo)
                .stream().map(IndicatorResultResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<MarketClassificationResponse> getClassifications(
            String symbol, String timeframe, Instant from, Instant to, int limit) {

        Instrument instrument = requireInstrument(symbol);
        int effectiveLimit = resolveLimit(limit);

        List<MarketClassification> results;
        if (from != null) {
            Instant effectiveTo = to != null ? to : Instant.now();
            results = classificationRepository.findByRange(
                    instrument.getId(), timeframe.toUpperCase(), from, effectiveTo);
            if (results.size() > effectiveLimit) {
                results = results.subList(0, effectiveLimit);
            }
        } else {
            results = classificationRepository.findLatest(
                    instrument.getId(), timeframe.toUpperCase(),
                    PageRequest.of(0, effectiveLimit)).reversed();
        }
        return results.stream().map(MarketClassificationResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<SwingPointResponse> getSwings(
            String symbol, String timeframe, Instant from, Instant to) {

        Instrument instrument = requireInstrument(symbol);
        Instant effectiveTo   = to   != null ? to   : Instant.now();
        Instant effectiveFrom = from != null ? from : Instant.EPOCH;

        return swingRepository.findByRange(
                instrument.getId(), timeframe.toUpperCase(), effectiveFrom, effectiveTo)
                .stream().map(SwingPointResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<StructureEventResponse> getStructureEvents(
            String symbol, String timeframe, Instant from, Instant to) {
        Instrument instrument = requireInstrument(symbol);
        Instant effectiveFrom = from != null ? from : Instant.EPOCH;
        Instant effectiveTo = to != null ? to : Instant.now();
        return structureEventRepository.findByRange(
                instrument.getId(), timeframe.toUpperCase(), effectiveFrom, effectiveTo)
                .stream().map(StructureEventResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<FairValueGapResponse> getFairValueGaps(
            String symbol, String timeframe, Instant from, Instant to) {
        Instrument instrument = requireInstrument(symbol);
        Instant effectiveFrom = from != null ? from : Instant.EPOCH;
        Instant effectiveTo = to != null ? to : Instant.now();
        if (effectiveTo.isBefore(effectiveFrom)) {
            throw new IllegalArgumentException("to must be on or after from.");
        }
        return fairValueGapRepository.findByRange(
                instrument.getId(), timeframe.toUpperCase(), effectiveFrom, effectiveTo)
                .stream().map(FairValueGapResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<LiquidityZoneResponse> getLiquidityZones(
            String symbol, String timeframe, Instant from, Instant to) {
        Instrument instrument = requireInstrument(symbol);
        Instant effectiveFrom = from != null ? from : Instant.EPOCH;
        Instant effectiveTo = to != null ? to : Instant.now();
        if (effectiveTo.isBefore(effectiveFrom)) {
            throw new IllegalArgumentException("to must be on or after from.");
        }
        return liquidityZoneRepository.findByRange(
                instrument.getId(), timeframe.toUpperCase(), effectiveFrom, effectiveTo)
                .stream().map(LiquidityZoneResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<SupportResistanceLevelResponse> getSrLevels(String symbol, String timeframe) {
        Instrument instrument = requireInstrument(symbol);
        return srRepository.findActiveByInstrumentAndTimeframe(
                instrument.getId(), timeframe.toUpperCase())
                .stream().map(SupportResistanceLevelResponse::from).toList();
    }

    // ── Persistence helpers ────────────────────────────────────────────────────

    private int persistIndicators(Instrument instrument, String timeframe,
                                   PythonAnalysisResponse result) {
        int saved = 0;
        for (var pt : result.indicators()) {
            if (pt.openTime() == null || pt.value() == null) continue;
            if (indicatorRepository
                    .existsByInstrumentIdAndTimeframeAndCandleTimeAndIndicatorNameAndIndicatorPeriod(
                            instrument.getId(), timeframe, pt.openTime(),
                            pt.indicator(), pt.period())) continue;
            try {
                IndicatorResult r = new IndicatorResult();
                r.setId(UUID.randomUUID());
                r.setInstrument(instrument);
                r.setTimeframe(timeframe);
                r.setCandleTime(pt.openTime());
                r.setIndicatorName(pt.indicator());
                r.setIndicatorPeriod(pt.period());
                r.setValue(pt.value());
                r.setComputedAt(Instant.now());
                indicatorRepository.save(r);
                saved++;
            } catch (DataIntegrityViolationException ignored) { /* concurrent duplicate */ }
        }
        return saved;
    }

    private int persistClassifications(Instrument instrument, String timeframe,
                                        PythonAnalysisResponse result) {
        int saved = 0;
        for (var cls : result.classifications()) {
            if (cls.openTime() == null) continue;
            if (classificationRepository.existsByInstrumentIdAndTimeframeAndCandleTime(
                    instrument.getId(), timeframe, cls.openTime())) continue;
            try {
                MarketClassification c = new MarketClassification();
                c.setId(UUID.randomUUID());
                c.setInstrument(instrument);
                c.setTimeframe(timeframe);
                c.setCandleTime(cls.openTime());
                c.setTrendDirection(cls.trendDirection());
                c.setTrendStrength(cls.trendStrength());
                c.setVolatilityRegime(cls.volatilityRegime());
                c.setAdxValue(cls.adxValue());
                c.setAtrValue(cls.atrValue());
                c.setAtrPercent(cls.atrPercent());
                c.setComputedAt(Instant.now());
                classificationRepository.save(c);
                saved++;
            } catch (DataIntegrityViolationException ignored) {}
        }
        return saved;
    }

    private int persistSwings(Instrument instrument, String timeframe,
                               PythonAnalysisResponse result) {
        int saved = 0;
        for (var sp : result.swingPoints()) {
            if (sp.openTime() == null || sp.price() == null) continue;
            if (swingRepository.existsByInstrumentIdAndTimeframeAndCandleTimeAndSwingTypeAndLookback(
                    instrument.getId(), timeframe, sp.openTime(),
                    sp.swingType(), sp.lookback())) continue;
            try {
                SwingPoint s = new SwingPoint();
                s.setId(UUID.randomUUID());
                s.setInstrument(instrument);
                s.setTimeframe(timeframe);
                s.setCandleTime(sp.openTime());
                s.setSwingType(sp.swingType());
                s.setPrice(sp.price());
                s.setLookback(sp.lookback());
                s.setConfirmed(sp.confirmed());
                s.setComputedAt(Instant.now());
                swingRepository.save(s);
                saved++;
            } catch (DataIntegrityViolationException ignored) {}
        }
        return saved;
    }

    private int persistStructureEvents(Instrument instrument, String timeframe,
                                       PythonAnalysisResponse result) {
        if (result.structureEvents() == null || result.structureEvents().isEmpty()) return 0;

        int saved = 0;
        for (var event : result.structureEvents()) {
            if (event == null || event.eventType() == null || event.direction() == null
                    || event.levelPrice() == null || event.pivotTime() == null
                    || event.confirmationTime() == null || event.breakTime() == null
                    || event.closePrice() == null || event.description() == null) {
                log.warn("Skipping incomplete structure event for {} {}", instrument.getSymbol(), timeframe);
                continue;
            }
            if (structureEventRepository
                    .existsByInstrumentIdAndTimeframeAndEventTypeAndDirectionAndPivotTimeAndBreakTime(
                            instrument.getId(), timeframe, event.eventType(), event.direction(),
                            event.pivotTime(), event.breakTime())) continue;
            try {
                StructureEvent entity = new StructureEvent();
                entity.setId(UUID.randomUUID());
                entity.setInstrument(instrument);
                entity.setTimeframe(timeframe);
                entity.setEventType(event.eventType());
                entity.setDirection(event.direction());
                entity.setLevelPrice(event.levelPrice());
                entity.setPivotTime(event.pivotTime());
                entity.setConfirmationTime(event.confirmationTime());
                entity.setBreakTime(event.breakTime());
                entity.setClosePrice(event.closePrice());
                entity.setDescription(event.description());
                entity.setComputedAt(Instant.now());
                structureEventRepository.save(entity);
                saved++;
            } catch (DataIntegrityViolationException ignored) {
                // A concurrent analysis run may have inserted the same event.
            }
        }
        return saved;
    }

    private int persistFairValueGaps(Instrument instrument, String timeframe,
                                     PythonAnalysisResponse result) {
        if (result.fvgZones() == null || result.fvgZones().isEmpty()) return 0;

        int saved = 0;
        for (var gap : result.fvgZones()) {
            if (gap == null || gap.direction() == null
                    || gap.lowerPrice() == null || gap.upperPrice() == null
                    || gap.gapSize() == null || gap.firstCandleTime() == null
                    || gap.formationTime() == null || gap.status() == null) {
                log.warn("Skipping incomplete FVG for {} {}", instrument.getSymbol(), timeframe);
                continue;
            }
            if (!List.of("BULLISH", "BEARISH").contains(gap.direction())
                    || !List.of("ACTIVE", "PARTIALLY_FILLED", "FILLED").contains(gap.status())
                    || gap.upperPrice().compareTo(gap.lowerPrice()) <= 0) {
                log.warn("Skipping invalid FVG for {} {}", instrument.getSymbol(), timeframe);
                continue;
            }

            var existing = fairValueGapRepository
                    .findByInstrument_IdAndTimeframeAndFormationTime(
                            instrument.getId(), timeframe, gap.formationTime());
            if (existing.isPresent()) {
                FairValueGap entity = existing.get();
                int oldRank = fvgStatusRank(entity.getStatus());
                int newRank = fvgStatusRank(gap.status());
                boolean changed = false;
                if (newRank > oldRank) {
                    entity.setStatus(gap.status());
                    changed = true;
                }
                if (gap.mitigationTime() != null
                        && (entity.getMitigationTime() == null
                        || gap.mitigationTime().isBefore(entity.getMitigationTime()))) {
                    entity.setMitigationTime(gap.mitigationTime());
                    changed = true;
                }
                if (changed) {
                    fairValueGapRepository.save(entity);
                    saved++;
                }
                continue;
            }

            FairValueGap entity = new FairValueGap();
            entity.setId(UUID.randomUUID());
            entity.setInstrument(instrument);
            entity.setTimeframe(timeframe);
            entity.setDirection(gap.direction());
            entity.setLowerPrice(gap.lowerPrice());
            entity.setUpperPrice(gap.upperPrice());
            entity.setGapSize(gap.gapSize());
            entity.setFirstCandleTime(gap.firstCandleTime());
            entity.setFormationTime(gap.formationTime());
            entity.setMitigationTime(gap.mitigationTime());
            entity.setStatus(gap.status());
            entity.setComputedAt(Instant.now());
            fairValueGapRepository.save(entity);
            saved++;
        }
        return saved;
    }

    private static int fvgStatusRank(String status) {
        return switch (status) {
            case "ACTIVE" -> 0;
            case "PARTIALLY_FILLED" -> 1;
            case "FILLED" -> 2;
            default -> -1;
        };
    }

    private int persistLiquidityZones(Instrument instrument, String timeframe,
                                      PythonAnalysisResponse result) {
        if (result.liquidityZones() == null || result.liquidityZones().isEmpty()) return 0;
        int saved = 0;
        for (var zone : result.liquidityZones()) {
            if (zone == null || zone.zoneType() == null || zone.levelPrice() == null
                    || zone.zoneLow() == null || zone.zoneHigh() == null || zone.tolerance() == null
                    || zone.touchCount() < 2 || zone.firstSeenAt() == null || zone.lastSeenAt() == null
                    || zone.zoneHigh().compareTo(zone.zoneLow()) <= 0) {
                log.warn("Skipping incomplete liquidity zone for {} {}", instrument.getSymbol(), timeframe);
                continue;
            }
            var existing = liquidityZoneRepository.findByInstrument_IdAndTimeframeAndZoneTypeAndFirstSeenAt(
                    instrument.getId(), timeframe, zone.zoneType(), zone.firstSeenAt());
            LiquidityZone entity = existing.orElseGet(LiquidityZone::new);
            if (existing.isEmpty()) {
                entity.setId(UUID.randomUUID());
                entity.setInstrument(instrument);
                entity.setTimeframe(timeframe);
                entity.setZoneType(zone.zoneType());
                entity.setFirstSeenAt(zone.firstSeenAt());
                entity.setComputedAt(Instant.now());
            }
            entity.setLevelPrice(zone.levelPrice());
            entity.setZoneLow(zone.zoneLow());
            entity.setZoneHigh(zone.zoneHigh());
            entity.setTolerance(zone.tolerance());
            entity.setTouchCount(zone.touchCount());
            entity.setLastSeenAt(zone.lastSeenAt());
            liquidityZoneRepository.save(entity);
            saved++;
        }
        return saved;
    }

    private int persistSrLevels(Instrument instrument, String timeframe,
                                 PythonAnalysisResponse result) {
        // SR levels are re-generated from scratch each analysis run.
        // Deactivate all existing active levels first, then persist the new set.
        List<SupportResistanceLevel> existing =
                srRepository.findActiveByInstrumentAndTimeframe(
                        instrument.getId(), timeframe);
        existing.forEach(l -> l.setActive(false));
        srRepository.saveAll(existing);

        int saved = 0;
        for (var lvl : result.srLevels()) {
            if (lvl.priceZoneLow() == null || lvl.priceZoneHigh() == null) continue;
            try {
                SupportResistanceLevel l = new SupportResistanceLevel();
                l.setId(UUID.randomUUID());
                l.setInstrument(instrument);
                l.setTimeframe(timeframe);
                l.setLevelType(lvl.levelType());
                l.setPriceZoneLow(lvl.priceZoneLow());
                l.setPriceZoneHigh(lvl.priceZoneHigh());
                l.setTouchCount(lvl.touchCount());
                l.setFirstSeenAt(lvl.firstSeenAt());
                l.setLastSeenAt(lvl.lastSeenAt());
                l.setActive(true);
                l.setComputedAt(Instant.now());
                srRepository.save(l);
                saved++;
            } catch (DataIntegrityViolationException ignored) {}
        }
        return saved;
    }

    // ── Helpers ────────────────────────────────────────────────────────────────

    private Instrument requireInstrument(String symbol) {
        return instrumentRepository.findBySymbol(symbol.toUpperCase())
                .orElseThrow(() -> new IllegalArgumentException("Unknown instrument: " + symbol));
    }

    private static int resolveLimit(Integer requested) {
        if (requested == null || requested <= 0) return DEFAULT_LIMIT;
        return Math.min(requested, MAX_LIMIT);
    }
}
