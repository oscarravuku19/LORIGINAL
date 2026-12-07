package com.loriginal.lft.strategies.scan;

import com.loriginal.lft.strategies.data.MarketSnapshotProvider;
import com.loriginal.lft.strategies.engine.DataQuality;
import com.loriginal.lft.strategies.engine.MarketSnapshot;
import com.loriginal.lft.strategies.engine.Strategy;
import com.loriginal.lft.strategies.engine.StrategyDecision;
import com.loriginal.lft.strategies.engine.StrategyDecision.Check;
import com.loriginal.lft.strategies.engine.StrategyDecision.Direction;
import com.loriginal.lft.strategies.engine.StrategyDecision.Status;
import com.loriginal.lft.strategies.engine.StrategyDecision.Trend;
import com.loriginal.lft.strategies.engine.StrategyInput;
import com.loriginal.lft.strategies.engine.TimeframeRequirement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Runs strategies over instruments. For each symbol it gathers one {@link MarketSnapshot} per required
 * timeframe (completed bars only), evaluates the strategy and keeps the latest {@link ScanReport} per
 * strategy in memory. Read-only: no database writes, no orders, no execution.
 */
@Service
public class StrategyScanService {

    private static final Logger log = LoggerFactory.getLogger(StrategyScanService.class);
    private static final Pattern SYMBOL = Pattern.compile("[A-Z0-9._#-]{3,20}");

    private final Map<String, Strategy> strategies;
    private final MarketSnapshotProvider data;
    private final StrategyScanProperties props;
    private final Clock clock;
    private final Map<String, ScanReport> latest = new ConcurrentHashMap<>();

    public StrategyScanService(List<Strategy> strategies, MarketSnapshotProvider data, StrategyScanProperties props, Clock clock) {
        this.strategies = strategies.stream().collect(Collectors.toMap(Strategy::id, Function.identity(),
                (a, b) -> { throw new IllegalStateException("Duplicate strategy id " + a.id()); }, LinkedHashMap::new));
        this.data = data;
        this.props = props;
        this.clock = clock;
    }

    public List<Strategy> strategies() {
        return List.copyOf(strategies.values());
    }

    public Strategy strategy(String id) {
        Strategy s = strategies.get(id);
        if (s == null) throw new IllegalArgumentException("Unknown strategy: " + id + ". Available: " + strategies.keySet());
        return s;
    }

    public List<String> defaultSymbols() {
        return props.symbols();
    }

    public Optional<ScanReport> latest(String strategyId) {
        strategy(strategyId);
        return Optional.ofNullable(latest.get(strategyId));
    }

    /** Scan the given symbols (or the configured defaults when null/empty) and remember the report. */
    public ScanReport scan(String strategyId, List<String> requested) {
        Strategy strategy = strategy(strategyId);
        List<String> symbols = normalise(requested == null || requested.isEmpty() ? props.symbols() : requested);
        Instant started = clock.instant();
        List<StrategyDecision> results = new ArrayList<>();
        for (String symbol : symbols) {
            results.add(evaluate(strategy, symbol));
        }
        Map<String, Long> counts = new LinkedHashMap<>();
        Arrays.stream(Status.values()).forEach(s -> counts.put(s.name(), 0L));
        results.forEach(r -> counts.merge(r.status().name(), 1L, Long::sum));
        ScanReport report = new ScanReport(strategy.id(), strategy.version(), started, clock.instant(), symbols, counts,
                results.stream().filter(r -> r.status() == Status.CANDIDATE).toList(), results);
        latest.put(strategy.id(), report);
        log.info("Strategy scan {} over {} symbols: {}", strategy.id(), symbols.size(), counts);
        return report;
    }

    /** Evaluate one symbol (not stored). */
    public StrategyDecision evaluate(String strategyId, String symbol) {
        return evaluate(strategy(strategyId), normalise(List.of(symbol)).getFirst());
    }

    private StrategyDecision evaluate(Strategy strategy, String symbol) {
        Instant now = clock.instant();
        Map<String, MarketSnapshot> snaps = new LinkedHashMap<>();
        try {
            for (TimeframeRequirement req : strategy.requirements()) {
                snaps.put(req.timeframe(), data.snapshot(symbol, req, now));
            }
            return strategy.evaluate(new StrategyInput(symbol, snaps, now));
        } catch (RuntimeException e) {
            log.error("Strategy {} failed for {}: {}", strategy.id(), symbol, e.getMessage(), e);
            Map<String, DataQuality> q = new LinkedHashMap<>();
            snaps.forEach((tf, m) -> q.put(tf, m.quality()));
            String reason = "evaluation error: " + e.getClass().getSimpleName() + ": " + e.getMessage();
            return new StrategyDecision(strategy.id(), strategy.version(), symbol, strategy.signalTimeframe(), Status.ERROR,
                    Direction.NONE, Trend.UNKNOWN, null, null, null, null, Map.of(), Map.of(), q,
                    List.of(new Check("evaluation", false, reason)), List.of(reason), now);
        }
    }

    private List<String> normalise(List<String> symbols) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String s : symbols) {
            String u = s == null ? "" : s.trim().toUpperCase();
            if (!SYMBOL.matcher(u).matches()) throw new IllegalArgumentException("Invalid symbol: '" + s + "'");
            out.add(u);
        }
        if (out.size() > props.maxSymbolsPerScan()) {
            throw new IllegalArgumentException("At most " + props.maxSymbolsPerScan() + " symbols per scan");
        }
        return List.copyOf(out);
    }
}
