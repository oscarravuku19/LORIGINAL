package com.loriginal.lft.strategies.data;

import com.loriginal.lft.market.dto.PythonCandleDto;
import com.loriginal.lft.market.service.MarketDataClient;
import com.loriginal.lft.market.service.MarketDataException;
import com.loriginal.lft.market.time.BrokerTimeConverter;
import com.loriginal.lft.market.time.BrokerTimeConverter.BrokerTimeException;
import com.loriginal.lft.strategies.data.IndicatorProvider.IndicatorUnavailableException;
import com.loriginal.lft.strategies.engine.Bar;
import com.loriginal.lft.strategies.engine.DataQuality;
import com.loriginal.lft.strategies.engine.DataStatus;
import com.loriginal.lft.strategies.engine.MarketSnapshot;
import com.loriginal.lft.strategies.engine.TimeframeRequirement;
import com.loriginal.lft.strategies.scan.StrategyScanProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Read-only market data for strategies: the latest completed bars straight from the Python/MT5
 * service (S2 contract), converted to UTC with {@link BrokerTimeConverter}, plus indicators.
 *
 * <p>Nothing is read from or written to the database, so stored legacy candles are neither used
 * nor touched. Every problem is reported as a {@link DataStatus}; this class never throws for
 * data problems and never repairs data.</p>
 *
 * <ul>
 *   <li>MT5's current bar, and any bar not yet closed by the clock, is excluded (never evaluated).</li>
 *   <li>INVALID: missing raw time, unexpected time basis, legacy open_time disagreeing with the raw
 *       time, raw time not aligned to the timeframe, bars not strictly ascending, DST gap/overlap,
 *       open time in the future, inconsistent or non-positive OHLC, a "current" bar before the end.</li>
 *   <li>UNAVAILABLE: Python/MT5 error, no bars (unknown/disabled symbol), indicator service failure.</li>
 *   <li>INSUFFICIENT: fewer completed bars than required, or a requested indicator undefined at the latest bar.</li>
 *   <li>STALE: latest completed bar closed more than (timeframe + grace) ago (market closed, feed stopped).</li>
 * </ul>
 */
@Service
public class LiveMarketSnapshotProvider implements MarketSnapshotProvider {

    private static final Logger log = LoggerFactory.getLogger(LiveMarketSnapshotProvider.class);
    private static final int PYTHON_MAX_LIMIT = 5000;
    public static final Map<String, Long> TF_SECONDS = Map.of(
            "M1", 60L, "M5", 300L, "M15", 900L, "M30", 1800L, "H1", 3600L, "H4", 14_400L, "D1", 86_400L);

    private final MarketDataClient client;
    private final BrokerTimeConverter converter;
    private final IndicatorProvider indicators;
    private final StrategyScanProperties props;

    public LiveMarketSnapshotProvider(MarketDataClient client, BrokerTimeConverter converter,
                                      IndicatorProvider indicators, StrategyScanProperties props) {
        this.client = client;
        this.converter = converter;
        this.indicators = indicators;
        this.props = props;
    }

    @Override
    public MarketSnapshot snapshot(String symbol, TimeframeRequirement req, Instant now) {
        String tf = req.timeframe();
        Long tfSeconds = TF_SECONDS.get(tf);
        if (tfSeconds == null) {
            return notValid(symbol, tf, DataStatus.INVALID, now, "timeframe " + tf + " is not supported by the strategy scanner");
        }

        // 1. Fetch the latest bars (one extra for MT5's current bar)
        List<PythonCandleDto> raw;
        try {
            raw = client.getCandlesByServerTime(symbol, tf, null, null, Math.min(req.barsToFetch() + 1, PYTHON_MAX_LIMIT));
        } catch (MarketDataException e) {
            log.warn("Strategy data unavailable for {} {}: {}", symbol, tf, e.getMessage());
            return notValid(symbol, tf, DataStatus.UNAVAILABLE, now, "market-data service error: " + e.getMessage());
        }
        if (raw.isEmpty()) {
            return notValid(symbol, tf, DataStatus.UNAVAILABLE, now,
                    "no bars returned (symbol unknown, not enabled on this broker, or MT5 has no history)");
        }

        // 2. Validate timestamps and prices; exclude the current / not-yet-closed bar
        List<Bar> bars = new ArrayList<>();
        int excluded = 0;
        Long prev = null;
        Instant latestAllowedOpen = now.plusSeconds(props.futureToleranceSeconds());
        for (int i = 0; i < raw.size(); i++) {
            PythonCandleDto d = raw.get(i);
            boolean isLast = i == raw.size() - 1;
            String problem = contractProblem(d, tfSeconds, prev);
            if (problem != null) {
                return notValid(symbol, tf, DataStatus.INVALID, now, problem);
            }
            prev = d.serverTimeRaw();
            Instant open;
            try {
                open = converter.toUtc(d.serverTimeRaw());
            } catch (BrokerTimeException e) {
                return notValid(symbol, tf, DataStatus.INVALID, now, "DST conversion refused: " + e.getMessage());
            }
            if (open.isAfter(latestAllowedOpen)) {
                return notValid(symbol, tf, DataStatus.INVALID, now, "bar raw " + d.serverTimeRaw() + " opens at " + open
                        + ", in the future (now " + now + ")");
            }
            Instant close = open.plusSeconds(tfSeconds);
            boolean current = Boolean.TRUE.equals(d.isCurrentBar());
            boolean unconfirmed = d.isCurrentBar() == null || close.isAfter(now);
            if (current || unconfirmed) {
                if (!isLast && current) {
                    return notValid(symbol, tf, DataStatus.INVALID, now, "bar raw " + d.serverTimeRaw()
                            + " is flagged as MT5's current bar but is not the latest bar");
                }
                if (isLast || close.isAfter(now)) {
                    excluded++;
                    continue;
                }
            }
            bars.add(new Bar(open, close, d.serverTimeRaw(), d.open(), d.high(), d.low(), d.close(), d.tickVolume()));
        }
        if (bars.size() > req.barsToFetch()) {
            bars = new ArrayList<>(bars.subList(bars.size() - req.barsToFetch(), bars.size()));
        }

        // 3. Enough history?
        if (bars.size() < req.minBars()) {
            return snapshotOf(symbol, tf, bars, Map.of(), DataStatus.INSUFFICIENT, excluded, now,
                    List.of(bars.size() + " completed bars, at least " + req.minBars() + " required"));
        }

        // 4. Fresh?
        Bar last = bars.getLast();
        Instant staleBefore = now.minusSeconds(tfSeconds + props.staleGraceSeconds());
        if (last.closeTimeUtc().isBefore(staleBefore)) {
            return snapshotOf(symbol, tf, bars, Map.of(), DataStatus.STALE, excluded, now,
                    List.of("latest completed bar closed at " + last.closeTimeUtc() + ", more than " + tfSeconds + " s + "
                            + props.staleGraceSeconds() + " s grace before " + now + " (market closed or feed stopped)"));
        }

        // 5. Indicators
        Map<String, List<BigDecimal>> series;
        try {
            series = indicators.compute(symbol, tf, bars, req.indicators());
        } catch (IndicatorUnavailableException e) {
            return snapshotOf(symbol, tf, bars, Map.of(), DataStatus.UNAVAILABLE, excluded, now,
                    List.of("indicator service: " + e.getMessage()));
        }
        List<String> missing = new ArrayList<>();
        for (String key : req.indicators().keys()) {
            List<BigDecimal> s = series.get(key);
            if (s == null || s.size() != bars.size() || s.getLast() == null) {
                missing.add(key + " undefined at the latest completed bar");
            }
        }
        if (!missing.isEmpty()) {
            return snapshotOf(symbol, tf, bars, series, DataStatus.INSUFFICIENT, excluded, now, missing);
        }
        return snapshotOf(symbol, tf, bars, series, DataStatus.VALID, excluded, now, List.of());
    }

    /** First S2-contract or price problem of this bar, or null. */
    public static String contractProblem(PythonCandleDto d, long tfSeconds, Long prevRaw) {
        Long r = d.serverTimeRaw();
        if (r == null) return "bar without server_time_raw (Python service not on the S2 contract)";
        if (!PythonCandleDto.TIME_BASIS_SERVER_WALL.equals(d.timeBasis())) return "unexpected time_basis '" + d.timeBasis() + "' at raw " + r;
        if (d.openTime() == null || d.openTime().getNano() != 0 || d.openTime().getEpochSecond() != r) {
            return "legacy open_time " + d.openTime() + " disagrees with server_time_raw " + r;
        }
        if (r % tfSeconds != 0) return "raw " + r + " is not aligned to the " + tfSeconds + " s timeframe";
        if (prevRaw != null && r <= prevRaw) return "bars not strictly ascending: raw " + prevRaw + " then " + r;
        BigDecimal o = d.open(), h = d.high(), l = d.low(), c = d.close();
        if (o == null || h == null || l == null || c == null) return "missing OHLC at raw " + r;
        if (o.signum() <= 0 || h.signum() <= 0 || l.signum() <= 0 || c.signum() <= 0) return "non-positive price at raw " + r;
        if (h.compareTo(l) < 0 || h.compareTo(o.max(c)) < 0 || l.compareTo(o.min(c)) > 0) return "inconsistent OHLC at raw " + r;
        return null;
    }

    private static MarketSnapshot notValid(String symbol, String tf, DataStatus status, Instant now, String reason) {
        return MarketSnapshot.notValid(symbol, tf, DataQuality.of(status, now, reason));
    }

    private static MarketSnapshot snapshotOf(String symbol, String tf, List<Bar> bars, Map<String, List<BigDecimal>> series,
                                             DataStatus status, int excluded, Instant now, List<String> reasons) {
        Bar last = bars.isEmpty() ? null : bars.getLast();
        DataQuality q = new DataQuality(status, bars.size(), excluded, last != null ? last.openTimeUtc() : null,
                last != null ? last.closeTimeUtc() : null, now, reasons);
        return new MarketSnapshot(symbol, tf, bars, series, q);
    }
}
