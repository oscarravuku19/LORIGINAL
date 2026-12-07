package com.loriginal.lft.market.health;

import com.loriginal.lft.market.dto.PythonCandleDto;
import com.loriginal.lft.market.health.DataHealthResponse.BarHealth;
import com.loriginal.lft.market.health.DataHealthResponse.SymbolHealth;
import com.loriginal.lft.market.service.MarketDataClient;
import com.loriginal.lft.market.service.MarketDataException;
import com.loriginal.lft.market.tick.TickClient;
import com.loriginal.lft.market.tick.TickResponse;
import com.loriginal.lft.market.tick.TickService;
import com.loriginal.lft.market.time.BrokerTimeConverter;
import com.loriginal.lft.market.time.BrokerTimeConverter.BrokerTimeException;
import com.loriginal.lft.strategies.data.LiveMarketSnapshotProvider;
import com.loriginal.lft.strategies.scan.StrategyScanProperties;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Read-only data health of the live feed: for each symbol the latest tick and the latest COMPLETED
 * H1 and H4 bar, each with a status and reasons. No database, no indicators, nothing is repaired.
 *
 * <p>Bar rules are those of the strategy scanner ({@link LiveMarketSnapshotProvider#contractProblem}
 * and the stale grace of {@link StrategyScanProperties}), so a symbol reported FRESH here is one the
 * scanner would accept for freshness. STALE is expected while the FX market is closed.</p>
 */
@Service
public class DataHealthService {

    static final List<String> TIMEFRAMES = List.of("H1", "H4");
    /** Python returns the forming bar too; ask for a few completed bars to validate ordering. */
    static final int BARS_REQUESTED = 4;

    private final MarketDataClient candles;
    private final TickService ticks;
    private final BrokerTimeConverter converter;
    private final Clock clock;
    private final StrategyScanProperties props;

    public DataHealthService(MarketDataClient candles, TickService ticks, BrokerTimeConverter converter,
                             Clock clock, StrategyScanProperties props) {
        this.candles = candles;
        this.ticks = ticks;
        this.converter = converter;
        this.clock = clock;
        this.props = props;
    }

    /**
     * @param symbols requested symbols; null or empty selects the strategy scan symbols
     * @throws IllegalArgumentException for an invalid symbol or more than {@code maxSymbolsPerScan} symbols
     */
    public DataHealthResponse health(List<String> symbols) {
        List<String> list = normalise(symbols);
        Instant now = clock.instant();
        List<SymbolHealth> out = new ArrayList<>();
        HealthStatus overall = HealthStatus.FRESH;
        for (String s : list) {
            SymbolHealth h = symbol(s, now);
            overall = HealthStatus.worst(overall, h.status());
            out.add(h);
        }
        return new DataHealthResponse(overall, now, converter.ruleId(), List.copyOf(out));
    }

    List<String> normalise(List<String> requested) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        if (requested == null || requested.isEmpty()) {
            set.addAll(props.symbols());
        } else {
            for (String raw : requested) {
                if (raw == null || raw.isBlank()) continue;
                String s = raw.trim().toUpperCase(Locale.ROOT);
                if (!TickClient.SYMBOL.matcher(s).matches()) {
                    throw new IllegalArgumentException("Invalid symbol.");
                }
                set.add(s);
            }
            if (set.isEmpty()) set.addAll(props.symbols());
        }
        if (set.size() > props.maxSymbolsPerScan()) {
            throw new IllegalArgumentException("At most " + props.maxSymbolsPerScan() + " symbols per request.");
        }
        return List.copyOf(set);
    }

    private SymbolHealth symbol(String symbol, Instant now) {
        TickResponse tick = ticks.tick(symbol);
        HealthStatus status = HealthStatus.valueOf(tick.status().name());
        BarHealth h1 = null, h4 = null;
        for (String tf : TIMEFRAMES) {
            BarHealth b = bars(symbol, tf, now);
            status = HealthStatus.worst(status, b.status());
            if (tf.equals("H1")) h1 = b; else h4 = b;
        }
        return new SymbolHealth(symbol, status, tick, h1, h4);
    }

    BarHealth bars(String symbol, String tf, Instant now) {
        long tfSeconds = LiveMarketSnapshotProvider.TF_SECONDS.get(tf);
        List<PythonCandleDto> raw;
        try {
            raw = candles.getCandlesByServerTime(symbol, tf, null, null, BARS_REQUESTED);
        } catch (MarketDataException e) {
            return bad(tf, HealthStatus.UNAVAILABLE, 0, "market-data service error: " + e.getMessage());
        }
        if (raw.isEmpty()) {
            return bad(tf, HealthStatus.UNAVAILABLE, 0,
                    "no bars returned (symbol unknown, not enabled on this broker, or MT5 has no history)");
        }
        Instant latestAllowedOpen = now.plusSeconds(props.futureToleranceSeconds());
        Long prev = null;
        PythonCandleDto latest = null;
        Instant latestOpen = null;
        for (int i = 0; i < raw.size(); i++) {
            PythonCandleDto d = raw.get(i);
            String problem = LiveMarketSnapshotProvider.contractProblem(d, tfSeconds, prev);
            if (problem != null) return bad(tf, HealthStatus.INVALID, raw.size(), problem);
            prev = d.serverTimeRaw();
            Instant open;
            try {
                open = converter.toUtc(d.serverTimeRaw());
            } catch (BrokerTimeException e) {
                return bad(tf, HealthStatus.INVALID, raw.size(), "DST conversion refused: " + e.getMessage());
            }
            if (open.isAfter(latestAllowedOpen)) {
                return bad(tf, HealthStatus.INVALID, raw.size(),
                        "bar raw " + d.serverTimeRaw() + " opens at " + open + ", in the future (now " + now + ")");
            }
            boolean current = Boolean.TRUE.equals(d.isCurrentBar());
            if (current && i != raw.size() - 1) {
                return bad(tf, HealthStatus.INVALID, raw.size(),
                        "bar raw " + d.serverTimeRaw() + " is flagged as MT5's current bar but is not the latest bar");
            }
            boolean closed = !current && d.isCurrentBar() != null && !open.plusSeconds(tfSeconds).isAfter(now);
            if (closed) {
                latest = d;
                latestOpen = open;
            }
        }
        if (latest == null) {
            return bad(tf, HealthStatus.UNAVAILABLE, raw.size(), "no completed bar among the " + raw.size() + " bars returned");
        }
        Instant close = latestOpen.plusSeconds(tfSeconds);
        long ageSeconds = Duration.between(close, now).getSeconds();
        long maxAge = tfSeconds + props.staleGraceSeconds();
        if (ageSeconds > maxAge) {
            return new BarHealth(tf, HealthStatus.STALE, latestOpen, close, latest.serverTimeRaw(), ageSeconds, raw.size(),
                    "latest completed bar closed " + ageSeconds + " s ago (limit " + maxAge + " s): market closed or feed stopped");
        }
        return new BarHealth(tf, HealthStatus.FRESH, latestOpen, close, latest.serverTimeRaw(), ageSeconds, raw.size(), null);
    }

    private static BarHealth bad(String tf, HealthStatus status, int returned, String reason) {
        return new BarHealth(tf, status, null, null, null, null, returned, reason);
    }
}
