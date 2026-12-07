package com.loriginal.lft.backtest;

import com.loriginal.lft.backtest.BacktestReport.Metrics;
import com.loriginal.lft.broker.BrokerStateProvider;
import com.loriginal.lft.broker.BrokerStateProvider.BrokerUnavailableException;
import com.loriginal.lft.broker.SymbolSpec;
import com.loriginal.lft.risk.api.RiskEngine;
import com.loriginal.lft.strategies.data.IndicatorProvider;
import com.loriginal.lft.strategies.engine.Strategy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Runs backtests synchronously and keeps the reports in memory (nothing is persisted; reports are lost on restart).
 * Only one run executes at a time. The risk engine and the broker spec source are resolved lazily so the application
 * still starts when they are absent; a run then fails with a clear message.
 */
@Service
public class BacktestService {

    private static final Logger log = LoggerFactory.getLogger(BacktestService.class);
    private static final String SYMBOL_PATTERN = "[A-Za-z0-9._#-]{1,32}";

    /** Compact list entry. */
    public record Summary(String id, String resultType, Instant createdAt, String strategyId, List<String> symbols, Instant fromUtc,
                          Instant toUtc, int trades, BigDecimal netProfit, BigDecimal netReturnPercent, BigDecimal maxDrawdownPercent,
                          BigDecimal winRate, BigDecimal profitFactor, boolean insufficientSample) {
    }

    private final Map<String, Strategy> strategies = new LinkedHashMap<>();
    private final HistoricalBarSource source;
    private final IndicatorProvider indicators;
    private final ObjectProvider<RiskEngine> riskEngine;
    private final ObjectProvider<BrokerStateProvider> broker;
    private final BacktestProperties props;
    private final Clock clock;

    private final ReentrantLock runLock = new ReentrantLock();
    private final Map<String, BacktestReport> runs = Collections.synchronizedMap(new LinkedHashMap<>());

    @Autowired
    public BacktestService(List<Strategy> strategies, HistoricalBarSource source, IndicatorProvider indicators,
                           ObjectProvider<RiskEngine> riskEngine, ObjectProvider<BrokerStateProvider> broker, BacktestProperties props) {
        this(strategies, source, indicators, riskEngine, broker, props, Clock.systemUTC());
    }

    BacktestService(List<Strategy> strategies, HistoricalBarSource source, IndicatorProvider indicators,
                    ObjectProvider<RiskEngine> riskEngine, ObjectProvider<BrokerStateProvider> broker, BacktestProperties props, Clock clock) {
        strategies.forEach(s -> this.strategies.put(s.id(), s));
        this.source = source;
        this.indicators = indicators;
        this.riskEngine = riskEngine;
        this.broker = broker;
        this.props = props;
        this.clock = clock;
    }

    /**
     * @throws IllegalArgumentException      invalid request (HTTP 400)
     * @throws BacktestDataException         data problem, run aborted (HTTP 422)
     * @throws BacktestUnavailableException  risk engine / broker specs unavailable (HTTP 503)
     * @throws IllegalStateException         another run is in progress (HTTP 409)
     */
    public BacktestReport run(BacktestRequest req) {
        if (req == null) throw new IllegalArgumentException("request body is required");
        Strategy strategy = strategies.get(req.strategyId());
        if (strategy == null) {
            throw new IllegalArgumentException("unknown strategy '" + req.strategyId() + "'; available: " + strategies.keySet());
        }
        List<String> symbols = normaliseSymbols(req.symbols());
        BacktestParams params = new BacktestParams(strategy.id(), symbols, req.fromUtc(), req.toUtc(),
                orElse(req.initialBalance(), props.defaultInitialBalance()),
                req.accountCurrency() != null ? req.accountCurrency().trim().toUpperCase() : props.defaultAccountCurrency(),
                req.spreadMode() != null ? req.spreadMode() : props.defaultSpreadMode(), req.fixedSpreadPoints(),
                orElse(req.slippagePoints(), props.defaultSlippagePoints()),
                orElse(req.commissionPerLotPerSide(), props.defaultCommissionPerLotPerSide()), req.maxHoldingBars(),
                props.staleGraceSeconds());
        if (Duration.between(params.fromUtc(), params.toUtc()).toDays() > props.maxWindowDays()) {
            throw new IllegalArgumentException("window longer than " + props.maxWindowDays() + " days");
        }
        if (params.toUtc().isAfter(clock.instant())) {
            throw new IllegalArgumentException("toUtc is in the future");
        }
        RiskEngine risk = riskEngine.getIfAvailable();
        if (risk == null) throw new BacktestUnavailableException("no RiskEngine bean is available; a backtest must use the real risk engine");

        if (!runLock.tryLock()) throw new IllegalStateException("another backtest is already running");
        try {
            Map<String, SymbolSpec> specs = new LinkedHashMap<>();
            String specSource;
            if (req.specs() != null && !req.specs().isEmpty()) {
                specSource = "REQUEST";
                for (String s : symbols) {
                    SymbolSpec sp = req.specs().get(s);
                    if (sp == null) throw new IllegalArgumentException("specs supplied but missing for " + s);
                    specs.put(s, sp);
                }
            } else {
                specSource = "BROKER (BrokerStateProvider at run time)";
                BrokerStateProvider bsp = broker.getIfAvailable();
                if (bsp == null) {
                    throw new BacktestUnavailableException("no BrokerStateProvider bean is available; supply 'specs' in the request");
                }
                for (String s : symbols) {
                    try {
                        SymbolSpec sp = bsp.symbolSpec(s);
                        if (sp == null) throw new BacktestUnavailableException("broker returned no spec for " + s + "; supply 'specs' in the request");
                        specs.put(s, sp);
                    } catch (BrokerUnavailableException e) {
                        throw new BacktestUnavailableException("broker spec for " + s + " unavailable: " + e.getMessage()
                                + " (supply 'specs' in the request to run without the broker)", e);
                    }
                }
            }
            String id = UUID.randomUUID().toString();
            log.info("Backtest {} started: strategy={} symbols={} {}..{}", id, strategy.id(), symbols, params.fromUtc(), params.toUtc());
            BacktestReport report = new BacktestEngine(source, indicators, risk).run(id, clock.instant(), params, strategy, specs, specSource);
            store(report);
            log.info("Backtest {} finished: {} trades", id, report.summary().trades());
            return report;
        } finally {
            runLock.unlock();
        }
    }

    public List<Summary> list() {
        List<BacktestReport> all;
        synchronized (runs) {
            all = new ArrayList<>(runs.values());
        }
        Collections.reverse(all);
        return all.stream().map(BacktestService::summary).toList();
    }

    public Optional<BacktestReport> get(String id) {
        return Optional.ofNullable(runs.get(id));
    }

    private void store(BacktestReport report) {
        synchronized (runs) {
            runs.put(report.id(), report);
            while (runs.size() > props.maxStoredRuns()) {
                runs.remove(runs.keySet().iterator().next());
            }
        }
    }

    static Summary summary(BacktestReport r) {
        Metrics m = r.summary();
        return new Summary(r.id(), r.resultType(), r.createdAt(), r.strategyId(), r.parameters().symbols(), r.parameters().fromUtc(),
                r.parameters().toUtc(), m.trades(), m.netProfit(), m.netReturnPercent(), m.maxDrawdownPercent(), m.winRate(),
                m.profitFactor(), r.insufficientSample());
    }

    private List<String> normaliseSymbols(List<String> in) {
        if (in == null || in.isEmpty()) throw new IllegalArgumentException("symbols must not be empty");
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String s : in) {
            if (s == null || !s.trim().matches(SYMBOL_PATTERN)) throw new IllegalArgumentException("invalid symbol '" + s + "'");
            out.add(s.trim().toUpperCase());
        }
        if (out.size() > props.maxSymbols()) throw new IllegalArgumentException("at most " + props.maxSymbols() + " symbols per run");
        return List.copyOf(out);
    }

    private static BigDecimal orElse(BigDecimal v, BigDecimal d) {
        return v != null ? v : d;
    }
}
