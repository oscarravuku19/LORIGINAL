package com.loriginal.lft.strategies.scheduler;

import com.loriginal.lft.strategies.engine.StrategyDecision;
import com.loriginal.lft.strategies.lifecycle.CandidateLifecycleService;
import com.loriginal.lft.strategies.lifecycle.TradeCandidate;
import com.loriginal.lft.strategies.scan.ScanReport;
import com.loriginal.lft.strategies.scan.StrategyScanService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Scans after each completed H1 bar (cron, UTC) or on request, persists new candidates through the lifecycle
 * (duplicates per signal bar are ignored), submits them to the risk gateway and expires superseded ones.
 * Never executes. One scan at a time: an overlapping request is recorded as SKIPPED.
 */
@Service
public class AutoScanService {

    private static final Logger log = LoggerFactory.getLogger(AutoScanService.class);

    private final StrategyScanService scanner;
    private final CandidateLifecycleService lifecycle;
    private final ScanRunRepository runs;
    private final ScannerProperties props;
    private final Clock clock;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicReference<RunSummary> last = new AtomicReference<>();

    public AutoScanService(StrategyScanService scanner, CandidateLifecycleService lifecycle, ScanRunRepository runs,
                           ScannerProperties props, Clock clock) {
        this.scanner = scanner;
        this.lifecycle = lifecycle;
        this.runs = runs;
        this.props = props;
        this.clock = clock;
    }

    public record RunSummary(UUID runId, String trigger, String status, Instant startedAt, Instant completedAt, long durationMs,
                             Map<String, Long> statusCounts, int candidatesCreated, int duplicatesSkipped, int riskApproved,
                             int riskRejected, int expired, String message) {
    }

    public record Status(boolean autoEnabled, String cron, String strategyId, List<String> symbols, boolean running,
                         boolean marketClosedNow, RunSummary lastRun) {
    }

    @Scheduled(cron = "${lft.scanner.cron:20 0 * * * *}", zone = "UTC")
    public void scheduled() {
        if (!props.autoEnabled()) return;
        run("SCHEDULED");
    }

    /** Run a scan now. Returns the run summary (SKIPPED if another scan is running or the market is closed). */
    public RunSummary run(String trigger) {
        Instant started = clock.instant();
        UUID id = UUID.randomUUID();
        if ("SCHEDULED".equals(trigger) && marketClosed(started)) {
            return record(skip(id, trigger, started, "FX market closed (weekend window Fri 21:00 – Sun 21:00 UTC)"));
        }
        if (!running.compareAndSet(false, true)) {
            return record(skip(id, trigger, started, "Another scan is still running; overlapping scan skipped."));
        }
        try {
            List<String> symbols = props.symbols().isEmpty() ? scanner.defaultSymbols() : props.symbols();
            runs.start(id, props.strategyId(), trigger, symbols, started);
            int created = 0, dup = 0, approved = 0, rejected = 0, expired;
            String status = "COMPLETED", message = null;
            Map<String, Long> counts = Map.of();
            try {
                expired = lifecycle.expireDue();
                ScanReport report = scanner.scan(props.strategyId(), symbols);
                counts = report.statusCounts();
                Map<String, Object> params = scanner.strategy(props.strategyId()).parameters();
                for (StrategyDecision d : report.candidates()) {
                    Optional<TradeCandidate> c = lifecycle.create(d, params, id);
                    if (c.isEmpty()) { dup++; continue; }
                    created++;
                    if (props.evaluateRisk()) {
                        TradeCandidate after = lifecycle.evaluateRisk(c.get().id());
                        switch (after.state()) {
                            case RISK_APPROVED -> approved++;
                            case RISK_REJECTED -> rejected++;
                            default -> { }
                        }
                    }
                }
                long errors = counts.getOrDefault("ERROR", 0L);
                if (errors > 0) message = errors + " instrument evaluation(s) ended in ERROR; see the scan report.";
            } catch (RuntimeException e) {
                status = "FAILED";
                expired = 0;
                message = e.getClass().getSimpleName() + ": " + e.getMessage();
                log.error("Scan {} failed: {}", id, message, e);
            }
            Instant done = clock.instant();
            long ms = Duration.between(started, done).toMillis();
            try {
                runs.finish(id, status, done, ms, counts, created, dup, expired, message);
            } catch (RuntimeException e) {
                log.error("Could not record scan run {}: {}", id, e.getMessage());
            }
            return record(new RunSummary(id, trigger, status, started, done, ms, counts, created, dup, approved, rejected, expired, message));
        } finally {
            running.set(false);
        }
    }

    public Status status() {
        return new Status(props.autoEnabled(), props.cron(), props.strategyId(),
                props.symbols().isEmpty() ? scanner.defaultSymbols() : props.symbols(), running.get(), marketClosed(clock.instant()), last.get());
    }

    public List<Map<String, Object>> recentRuns(int limit) {
        return runs.recent(Math.max(1, Math.min(limit, 200)));
    }

    /** FX weekend: Friday 21:00 UTC to Sunday 21:00 UTC (conservative for both DST regimes). */
    static boolean marketClosed(Instant t) {
        ZonedDateTime z = t.atZone(ZoneOffset.UTC);
        DayOfWeek d = z.getDayOfWeek();
        int h = z.getHour();
        return d == DayOfWeek.SATURDAY || (d == DayOfWeek.FRIDAY && h >= 21) || (d == DayOfWeek.SUNDAY && h < 21);
    }

    private RunSummary skip(UUID id, String trigger, Instant at, String message) {
        try {
            runs.skipped(id, props.strategyId(), trigger, at, message);
        } catch (RuntimeException e) {
            log.warn("Could not record skipped scan: {}", e.getMessage());
        }
        return new RunSummary(id, trigger, "SKIPPED", at, at, 0, Map.of(), 0, 0, 0, 0, 0, message);
    }

    private RunSummary record(RunSummary s) {
        last.set(s);
        return s;
    }
}
