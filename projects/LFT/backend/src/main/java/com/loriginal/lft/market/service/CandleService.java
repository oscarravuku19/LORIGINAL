package com.loriginal.lft.market.service;

import com.loriginal.lft.market.dto.CandleResponse;
import com.loriginal.lft.market.dto.CandleSourceResponse;
import com.loriginal.lft.market.dto.IngestResult;
import com.loriginal.lft.market.dto.PythonCandleDto;
import com.loriginal.lft.market.dto.PythonMt5StatusDto;
import com.loriginal.lft.market.entity.BrokerInstrument;
import com.loriginal.lft.market.entity.Candle;
import com.loriginal.lft.market.entity.MarketDataSync;
import com.loriginal.lft.market.entity.TimeStatus;
import com.loriginal.lft.market.entity.Timeframe;
import com.loriginal.lft.market.repository.BrokerInstrumentRepository;
import com.loriginal.lft.market.repository.CandleRepository;
import com.loriginal.lft.market.repository.InstrumentRepository;
import com.loriginal.lft.market.repository.MarketDataSyncRepository;
import com.loriginal.lft.market.time.BrokerTimeConverter;
import com.loriginal.lft.market.time.BrokerTimeConverter.BrokerTimestamp;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Stored-candle queries and candle ingestion from the Python market-data service.
 *
 * <h2>Timestamp handling (S4)</h2>
 * <ul>
 *   <li>C2: UTC request bounds are converted to raw broker server time with
 *       {@link BrokerTimeConverter#toServerWallSeconds} and sent as integer
 *       {@code server_from}/{@code server_to} (half-open). No datetimes are sent.</li>
 *   <li>C1: every bar's {@code server_time_raw} is converted to true UTC with the strict
 *       converter. A bar in a DST gap or overlap fails the whole request; nothing is guessed.</li>
 *   <li>The raw value, rule id and {@link TimeStatus#UTC_CONVERTED} are stored with each new candle.</li>
 *   <li>D13: incremental ingestion resumes at the stored maximum raw time + 1 and reads forward.</li>
 *   <li>MT5's current (possibly forming) bar is never persisted.</li>
 *   <li>A series that still holds legacy rows is never written to or UTC-filtered.</li>
 * </ul>
 */
@Service
public class CandleService {

    private static final Logger log = LoggerFactory.getLogger(CandleService.class);
    private static final int DEFAULT_LIMIT = 500;
    private static final int MAX_LIMIT = 5000;
    /** Python's maximum page size ({@code candle_max_limit}). */
    static final int PAGE_SIZE = 5000;
    /** Safety bound on pages per window (5,000,000 bars). */
    static final int MAX_PAGES = 1000;
    private static final int IN_CHUNK = 1000;

    private final CandleRepository candleRepository;
    private final InstrumentRepository instrumentRepository;
    private final BrokerInstrumentRepository brokerInstrumentRepository;
    private final MarketDataSyncRepository syncRepository;
    private final MarketDataClient marketDataClient;
    private final CandleValidationService validationService;
    private final BrokerTimeConverter converter;
    private final Clock clock;

    public CandleService(
            CandleRepository candleRepository,
            InstrumentRepository instrumentRepository,
            BrokerInstrumentRepository brokerInstrumentRepository,
            MarketDataSyncRepository syncRepository,
            MarketDataClient marketDataClient,
            CandleValidationService validationService,
            BrokerTimeConverter converter,
            Clock clock
    ) {
        this.candleRepository = candleRepository;
        this.instrumentRepository = instrumentRepository;
        this.brokerInstrumentRepository = brokerInstrumentRepository;
        this.syncRepository = syncRepository;
        this.marketDataClient = marketDataClient;
        this.validationService = validationService;
        this.converter = converter;
        this.clock = clock;
    }

    // ── Query ─────────────────────────────────────────────────────────────────

    /**
     * Retrieve stored candles from the database.
     *
     * <p>C8: {@code from}/{@code to} are true UTC and are compared with {@code open_time}. That is
     * only correct for {@link TimeStatus#UTC_CONVERTED} series, so a time filter on a series that
     * still holds legacy rows is refused ({@link LegacyTimeSeriesException}). Without a filter the
     * most recent candles are returned as before, each flagged with its {@code timeStatus}.</p>
     *
     * @param symbol    canonical symbol (e.g. "EURUSD")
     * @param timeframe timeframe label (e.g. "H1")
     * @param from      optional start time (UTC, inclusive)
     * @param to        optional end time (UTC, inclusive; defaults to now)
     * @param limit     max candles (capped at {@value MAX_LIMIT})
     */
    @Transactional(readOnly = true)
    public List<CandleResponse> getCandles(
            String symbol, String timeframe, Instant from, Instant to, int limit) {
        return getCandles(symbol, timeframe, null, null, from, to, limit);
    }

    @Transactional(readOnly = true)
    public List<CandleResponse> getCandles(
            String symbol, String timeframe, String brokerName, String brokerSymbol,
            Instant from, Instant to, int limit) {

        if ((brokerName == null) != (brokerSymbol == null)) {
            throw new IllegalArgumentException("brokerName and brokerSymbol must be supplied together.");
        }
        String tf = Timeframe.fromLabel(timeframe).getLabel();
        int effectiveLimit = Math.min(limit <= 0 ? DEFAULT_LIMIT : limit, MAX_LIMIT);

        var instrument = instrumentRepository.findBySymbol(symbol.toUpperCase())
                .orElseThrow(() -> new IllegalArgumentException("Unknown instrument: " + symbol));

        BrokerInstrument brokerInstrument = resolveCandleSource(
                instrument.getId(), symbol, brokerName, brokerSymbol, tf);
        if ((from != null || to != null) && hasLegacyRows(brokerInstrument.getId(), tf)) {
            throw new LegacyTimeSeriesException(symbol.toUpperCase() + " " + tf + " from "
                    + brokerInstrument.getBrokerName() + "/" + brokerInstrument.getBrokerSymbol()
                    + " is stored in legacy broker server wall-clock time; UTC from/to filters are unavailable.");
        }

        Instant effectiveTo = to != null ? to : clock.instant();
        PageRequest page = PageRequest.of(0, effectiveLimit);

        List<Candle> candles;
        if (from != null) {
            candles = candleRepository.findByBrokerInstrumentTimeframeAndRange(
                    brokerInstrument.getId(), tf, from, effectiveTo, page);
        } else {
            // No from: fetch most-recent N (newest first) then reverse to chronological
            candles = candleRepository.findLatestByBrokerInstrumentAndTimeframe(
                    brokerInstrument.getId(), tf, page).reversed();
        }

        long statuses = candles.stream().map(Candle::getTimeStatus).distinct().count();
        if (statuses > 1) {
            throw new IllegalStateException(symbol.toUpperCase() + " " + tf
                    + " contains both legacy and UTC-converted candles; refusing to return a mixed series.");
        }
        return candles.stream().map(CandleResponse::from).toList();
    }

    /** Lists the active broker series that have stored candles for this timeframe. */
    @Transactional(readOnly = true)
    public List<CandleSourceResponse> getStoredSources(String symbol, String timeframe) {
        String tf = Timeframe.fromLabel(timeframe).getLabel();
        var instrument = instrumentRepository.findBySymbol(symbol.toUpperCase())
                .orElseThrow(() -> new IllegalArgumentException("Unknown instrument: " + symbol));
        return candleRepository.findStoredSources(instrument.getId(), tf);
    }

    // ── Ingestion ─────────────────────────────────────────────────────────────

    /**
     * Fetch one page of candles from the Python service and persist the completed ones.
     *
     * @param from  UTC start (inclusive), or null to resume after the latest stored raw time
     *              (or, for an empty series, take the most recent {@code limit} bars)
     * @param to    UTC end (exclusive), or null for "up to MT5's current bar"; requires {@code from}
     * @param limit max candles requested from Python (capped at {@value MAX_LIMIT})
     */
    @Transactional
    public IngestResult ingestCandles(
            String brokerName, String brokerSymbol, String timeframe,
            Instant from, Instant to, int limit) {
        int effectiveLimit = Math.min(limit <= 0 ? DEFAULT_LIMIT : limit, MAX_LIMIT);
        return ingest(brokerName, brokerSymbol, timeframe, from, to, effectiveLimit, false);
    }

    /**
     * Ingest every bar whose UTC open time is in {@code [from, to)}, paging through Python until
     * the window is exhausted. Used by backfill (D12): bounded, forward, non-overlapping windows.
     */
    @Transactional
    public IngestResult ingestWindow(
            String brokerName, String brokerSymbol, String timeframe, Instant from, Instant to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        return ingest(brokerName, brokerSymbol, timeframe, from, to, PAGE_SIZE, true);
    }

    /** Throws {@link LegacyTimeSeriesException} if the series may not receive converted candles. */
    @Transactional(readOnly = true)
    public void assertWritable(BrokerInstrument bi, String timeframe) {
        String tf = Timeframe.fromLabel(timeframe).getLabel();
        if (hasLegacyRows(bi.getId(), tf)) {
            throw new LegacyTimeSeriesException(bi.getInstrument().getSymbol() + " " + tf
                    + " holds legacy broker wall-clock candles. Writing UTC-converted candles would mix"
                    + " timestamp conventions; ingestion and backfill for this series are blocked until S5.");
        }
    }

    // ── Internal ──────────────────────────────────────────────────────────────

    private BrokerInstrument resolveCandleSource(
            UUID instrumentId, String symbol, String brokerName, String brokerSymbol, String timeframe) {
        if (brokerName != null) {
            return brokerInstrumentRepository.findByBrokerNameAndBrokerSymbol(brokerName, brokerSymbol)
                    .filter(bi -> bi.isActive() && bi.getInstrument().getId().equals(instrumentId))
                    .orElseThrow(() -> new IllegalArgumentException("No active broker mapping for "
                            + symbol + " with brokerName='" + brokerName + "' and brokerSymbol='"
                            + brokerSymbol + "'."));
        }

        List<BrokerInstrument> mappings = brokerInstrumentRepository.findByInstrumentIdAndActiveTrue(instrumentId);
        if (mappings.isEmpty()) {
            throw new IllegalArgumentException("No active broker mapping exists for " + symbol + ".");
        }
        List<BrokerInstrument> populated = mappings.stream()
                .filter(bi -> candleRepository.countByBrokerInstrumentIdAndTimeframe(bi.getId(), timeframe) > 0)
                .toList();
        if (populated.size() == 1) return populated.getFirst();
        if (populated.isEmpty() && mappings.size() == 1) return mappings.getFirst();
        throw new IllegalStateException("Multiple broker candle sources exist for " + symbol
                + ". Specify both brokerName and brokerSymbol to select one source.");
    }

    private void assertCompatibleTimeRule(
            BrokerInstrument bi, String timeframe, BrokerTimeConverter activeConverter) {
        if (candleRepository.existsByBrokerInstrumentIdAndTimeframeAndTzRuleIdNot(
                bi.getId(), timeframe, activeConverter.ruleId())) {
            throw new IllegalStateException("Refusing to mix timestamp rules for "
                    + bi.getInstrument().getSymbol() + " " + timeframe + ". Existing candles use a "
                    + "different broker time rule; broker-specific candle storage/query separation "
                    + "is required before ingesting " + activeConverter.ruleId() + ".");
        }
    }

    private BrokerTimeConverter converterForConnectedServer() {
        PythonMt5StatusDto status = marketDataClient.getMt5Status()
                .filter(PythonMt5StatusDto::connected)
                .orElseThrow(() -> new IllegalStateException(
                        "MT5 status is unavailable or disconnected; refusing candle timestamp conversion."));
        BrokerTimeConverter selected = BrokerTimeConverter.forServer(status.server());
        // Reuse the configured bean when it is the selected rule (MetaQuotes-Demo).
        return selected.ruleId().equals(converter.ruleId()) ? converter : selected;
    }


    private IngestResult ingest(String brokerName, String brokerSymbol, String timeframe,
                                Instant from, Instant to, int pageLimit, boolean exhaustWindow) {
        String tf = Timeframe.fromLabel(timeframe).getLabel();
        if (to != null && from == null) {
            throw new IllegalArgumentException("'to' requires 'from'.");
        }
        if (from != null && to != null && !from.isBefore(to)) {
            throw new IllegalArgumentException("'from' must be before 'to'.");
        }

        BrokerInstrument bi = brokerInstrumentRepository.findByBrokerNameAndBrokerSymbol(brokerName, brokerSymbol)
                .orElseThrow(() -> new IllegalArgumentException(
                        "No broker instrument mapping found for broker='" + brokerName
                                + "' symbol='" + brokerSymbol + "'. "
                                + "Call POST /api/v1/market/instruments/sync first."));

        assertWritable(bi, tf);

        // Resolve the rule from the connected terminal identity, never from the user-defined
        // brokerName mapping. Unknown or disconnected terminals fail closed.
        BrokerTimeConverter activeConverter = converterForConnectedServer();
        assertCompatibleTimeRule(bi, tf, activeConverter);

        // ── Step 1: request bounds in raw broker server time (C2, D13) ────────
        Long serverFrom;
        Long serverTo = to != null ? activeConverter.toServerWallSeconds(to) : null;
        if (from != null) {
            serverFrom = activeConverter.toServerWallSeconds(from);
        } else {
            serverFrom = candleRepository.findMaxServerTimeRaw(bi.getId(), tf).map(r -> r + 1).orElse(null);
            log.debug("Incremental ingestion {} {}: server_from={}", brokerSymbol, tf, serverFrom);
        }

        // ── Step 2: fetch (forward), check the S2 contract ────────────────────
        List<PythonCandleDto> raw = fetch(brokerSymbol, tf, serverFrom, serverTo, pageLimit, exhaustWindow);
        if (raw.isEmpty()) {
            return IngestResult.empty("Python service returned 0 candles for " + brokerSymbol + " " + tf
                    + (serverFrom != null ? " from raw " + serverFrom : "") + ".");
        }

        // ── Step 3: convert to UTC (C1); skip the current / unconfirmed bar ───
        Instant now = clock.instant();
        List<BrokerBar> completed = new ArrayList<>();
        int skippedCurrent = 0;
        for (PythonCandleDto dto : raw) {
            BrokerTimestamp ts = activeConverter.convert(dto.serverTimeRaw()); // throws on DST gap/overlap
            if ((from != null && ts.utc().isBefore(from)) || (to != null && !ts.utc().isBefore(to))) {
                throw new IllegalStateException("Boundary invariant violated: raw " + dto.serverTimeRaw()
                        + " -> " + ts.utc() + " is outside the UTC window [" + from + ", " + to + ").");
            }
            if (!Boolean.FALSE.equals(dto.isCurrentBar()) || !isClosed(ts.utc(), tf, now)) {
                skippedCurrent++;
                continue;
            }
            completed.add(new BrokerBar(dto, ts));
        }

        // ── Step 4: validate (C5 uses converted UTC) ──────────────────────────
        List<BrokerBar> valid = validationService.validate(completed, brokerSymbol, tf);
        int rejected = completed.size() - valid.size();

        // ── Step 5: duplicates / conflicts by raw time, then insert ───────────
        Map<Long, Candle> existing = loadExisting(bi.getId(), tf, valid);
        List<Candle> toInsert = new ArrayList<>();
        int duplicates = 0;
        int conflicts = 0;
        for (BrokerBar b : valid) {
            Candle stored = existing.get(b.time().serverWallSeconds());
            if (stored == null) {
                toInsert.add(newCandle(bi, tf, b, now));
            } else if (sameValues(stored, b)) {
                duplicates++;
            } else {
                conflicts++;
                log.error("Conflicting candle NOT overwritten: {} {} raw={} stored[open_time={} o={} h={} l={} c={} v={}]"
                                + " incoming[open_time={} o={} h={} l={} c={} v={}]",
                        brokerSymbol, tf, b.time().serverWallSeconds(),
                        stored.getOpenTime(), stored.getOpenPrice(), stored.getHighPrice(), stored.getLowPrice(),
                        stored.getClosePrice(), stored.getTickVolume(),
                        b.time().utc(), b.dto().open(), b.dto().high(), b.dto().low(), b.dto().close(),
                        b.dto().tickVolume());
            }
        }

        // No catch: a constraint violation (e.g. a concurrent writer) fails the request and rolls
        // the transaction back. It is never reported as a duplicate.
        candleRepository.saveAll(toInsert);
        candleRepository.flush();
        int persisted = toInsert.size();

        updateSyncRecord(bi, tf, persisted);

        log.info("Ingestion complete — broker={} symbol={} timeframe={} server_from={} server_to={}: "
                        + "fetched={} skippedCurrent={} valid={} rejected={} persisted={} duplicates={} conflicts={}",
                brokerName, brokerSymbol, tf, serverFrom, serverTo,
                raw.size(), skippedCurrent, valid.size(), rejected, persisted, duplicates, conflicts);

        StringBuilder msg = new StringBuilder();
        msg.append(persisted).append(" new candles persisted");
        if (duplicates > 0) msg.append(", ").append(duplicates).append(" already stored");
        if (skippedCurrent > 0) msg.append(", ").append(skippedCurrent).append(" current/unconfirmed bar(s) not stored");
        if (rejected > 0) msg.append(", ").append(rejected).append(" rejected by validation");
        if (conflicts > 0) msg.append(", ").append(conflicts).append(" CONFLICTING with stored values (not overwritten)");
        msg.append('.');

        return new IngestResult(raw.size(), valid.size(), persisted, msg.toString(),
                duplicates, conflicts, skippedCurrent, rejected);
    }

    /** Fetch from Python and verify the S2 contract. Pages through the window if asked to. */
    private List<PythonCandleDto> fetch(String symbol, String tf, Long serverFrom, Long serverTo,
                                        int pageLimit, boolean exhaustWindow) {
        List<PythonCandleDto> all = new ArrayList<>();
        Long cursor = serverFrom;
        for (int pageNo = 1; ; pageNo++) {
            if (pageNo > MAX_PAGES) {
                throw new MarketDataException("Window [" + serverFrom + ", " + serverTo + ") needs more than "
                        + MAX_PAGES + " pages; use a smaller backfill range.");
            }
            List<PythonCandleDto> page = marketDataClient.getCandlesByServerTime(symbol, tf, cursor, serverTo, pageLimit);
            checkContract(page, serverFrom, serverTo, all.isEmpty() ? null : all.getLast().serverTimeRaw());
            all.addAll(page);
            if (!exhaustWindow || page.size() < pageLimit || cursor == null) {
                return all;
            }
            cursor = page.getLast().serverTimeRaw() + 1;
            if (serverTo != null && cursor >= serverTo) {
                return all;
            }
        }
    }

    private static void checkContract(List<PythonCandleDto> page, Long serverFrom, Long serverTo, Long previousRaw) {
        Long prev = previousRaw;
        for (PythonCandleDto d : page) {
            Long r = d.serverTimeRaw();
            if (r == null) {
                throw new MarketDataException("Python candle has no server_time_raw. The Python service must run"
                        + " the S2 contract; refusing to interpret open_time as UTC.");
            }
            if (!PythonCandleDto.TIME_BASIS_SERVER_WALL.equals(d.timeBasis())) {
                throw new MarketDataException("Unexpected time_basis '" + d.timeBasis() + "' at raw " + r + ".");
            }
            if (d.openTime() == null || d.openTime().getNano() != 0 || d.openTime().getEpochSecond() != r) {
                throw new MarketDataException("Legacy open_time " + d.openTime() + " disagrees with server_time_raw " + r + ".");
            }
            if ((serverFrom != null && r < serverFrom) || (serverTo != null && r >= serverTo)) {
                throw new MarketDataException("Python returned raw " + r + " outside the requested window ["
                        + serverFrom + ", " + serverTo + ").");
            }
            if (prev != null && r <= prev) {
                throw new MarketDataException("Python candles not strictly ascending by raw time: " + prev + " then " + r + ".");
            }
            prev = r;
        }
    }

    /** True if the bar starting at {@code utcOpen} has ended by {@code now} (second safeguard to is_current_bar). */
    static boolean isClosed(Instant utcOpen, String tf, Instant now) {
        long duration = switch (tf) {
            case "M1"  -> 60L;
            case "M5"  -> 300L;
            case "M15" -> 900L;
            case "M30" -> 1800L;
            case "H1"  -> 3600L;
            case "H4"  -> 14_400L;
            case "D1"  -> 86_400L;
            case "W1"  -> 604_800L;
            case "MN1" -> 31L * 86_400L; // longest month: conservative
            default    -> throw new IllegalArgumentException("Unknown timeframe: " + tf);
        };
        return !utcOpen.plusSeconds(duration).isAfter(now);
    }

    private Map<Long, Candle> loadExisting(UUID brokerInstrumentId, String tf, List<BrokerBar> bars) {
        Map<Long, Candle> map = new HashMap<>();
        List<Long> raws = bars.stream().map(b -> b.time().serverWallSeconds()).toList();
        for (int i = 0; i < raws.size(); i += IN_CHUNK) {
            for (Candle c : candleRepository.findByServerTimeRaws(
                    brokerInstrumentId, tf, raws.subList(i, Math.min(i + IN_CHUNK, raws.size())))) {
                map.put(c.getServerTimeRaw(), c);
            }
        }
        return map;
    }

    private Candle newCandle(BrokerInstrument bi, String tf, BrokerBar b, Instant now) {
        PythonCandleDto dto = b.dto();
        Candle c = new Candle();
        c.setId(UUID.randomUUID());
        c.setInstrument(bi.getInstrument());
        c.setBrokerInstrument(bi);
        c.setTimeframe(tf);
        c.setOpenTime(b.time().utc());
        c.setServerTimeRaw(b.time().serverWallSeconds());
        c.setTzRuleId(b.time().ruleId());
        c.setTimeStatus(TimeStatus.UTC_CONVERTED);
        c.setOpenPrice(dto.open());
        c.setHighPrice(dto.high());
        c.setLowPrice(dto.low());
        c.setClosePrice(dto.close());
        c.setTickVolume(dto.tickVolume());
        c.setRealVolume(dto.realVolume());
        c.setSpread(dto.spread());
        c.setCreatedAt(now);
        return c;
    }

    private static boolean sameValues(Candle s, BrokerBar b) {
        PythonCandleDto d = b.dto();
        return s.getTimeStatus() == TimeStatus.UTC_CONVERTED
                && Objects.equals(s.getTzRuleId(), b.time().ruleId())
                && Objects.equals(s.getOpenTime(), b.time().utc())
                && s.getOpenPrice().compareTo(d.open()) == 0
                && s.getHighPrice().compareTo(d.high()) == 0
                && s.getLowPrice().compareTo(d.low()) == 0
                && s.getClosePrice().compareTo(d.close()) == 0
                && s.getTickVolume() == d.tickVolume()
                && Objects.equals(s.getRealVolume(), d.realVolume())
                && Objects.equals(s.getSpread(), d.spread());
    }

    private boolean hasLegacyRows(UUID brokerInstrumentId, String tf) {
        return candleRepository.existsByBrokerInstrumentIdAndTimeframeAndTimeStatus(
                brokerInstrumentId, tf, TimeStatus.LEGACY_SERVER_WALL);
    }

    private void updateSyncRecord(BrokerInstrument bi, String timeframe, int candlesSynced) {
        Instant now = clock.instant();
        MarketDataSync sync = syncRepository
                .findByBrokerInstrumentIdAndTimeframe(bi.getId(), timeframe)
                .orElseGet(() -> {
                    MarketDataSync s = new MarketDataSync();
                    s.setId(UUID.randomUUID());
                    s.setBrokerInstrument(bi);
                    s.setTimeframe(timeframe);
                    s.setCreatedAt(now);
                    s.setUpdatedAt(now);
                    return s;
                });

        sync.setLastSyncedAt(now);
        sync.setUpdatedAt(now);
        sync.setCandlesSynced(sync.getCandlesSynced() + candlesSynced);

        candleRepository.findLatestCandleTime(bi.getId(), timeframe)
                .ifPresent(sync::setLastCandleTime);

        syncRepository.save(sync);
    }
}
