package com.loriginal.lft.system.monitor;

import com.loriginal.lft.common.ApiResponse;
import com.loriginal.lft.execution.ExecutionProperties;
import com.loriginal.lft.market.service.MarketDataClient;
import com.loriginal.lft.risk.api.KillSwitch;
import com.loriginal.lft.strategies.scheduler.AutoScanService;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.lang.management.ManagementFactory;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One-call system overview for the System Monitor page: Java, Python, MT5, database, scanner, kill switch,
 * execution permission, warnings. Read-only. Instrument freshness is served by {@code /api/v1/market/data-health}.
 */
@RestController
public class SystemMonitorController {

    private final MarketDataClient marketData;
    private final JdbcTemplate jdbc;
    private final AutoScanService scanner;
    private final KillSwitch killSwitch;
    private final ExecutionProperties execution;
    private final Clock clock;

    public SystemMonitorController(MarketDataClient marketData, JdbcTemplate jdbc, AutoScanService scanner, KillSwitch killSwitch,
                                   ExecutionProperties execution, Clock clock) {
        this.marketData = marketData;
        this.jdbc = jdbc;
        this.scanner = scanner;
        this.killSwitch = killSwitch;
        this.execution = execution;
        this.clock = clock;
    }

    public record Component(String name, String status, String detail) {
    }

    @GetMapping("/api/v1/system/monitor")
    public ResponseEntity<ApiResponse<Map<String, Object>>> monitor() {
        List<Component> components = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        long uptimeS = ManagementFactory.getRuntimeMXBean().getUptime() / 1000;
        components.add(new Component("java-backend", "UP", "uptime " + uptimeS + " s"));

        boolean python = marketData.isHealthy();
        components.add(new Component("python-service", python ? "UP" : "DOWN", python ? "GET /health ok" : "unreachable"));
        marketData.getMt5Status().ifPresentOrElse(
                s -> components.add(new Component("mt5", s.connected() ? "UP" : "DOWN", String.valueOf(s.message()))),
                () -> components.add(new Component("mt5", "UNKNOWN", "status unavailable")));

        Map<String, Object> db = new LinkedHashMap<>();
        try {
            db.put("database", jdbc.queryForObject("SELECT current_database()", String.class));
            db.put("flywayVersion", jdbc.queryForObject(
                    "SELECT max(version::int) FROM accounts.flyway_schema_history WHERE success", Integer.class));
            Boolean lifecycle = jdbc.queryForObject("SELECT to_regclass('strategies.trade_candidates') IS NOT NULL", Boolean.class);
            db.put("lifecycleTables", lifecycle);
            components.add(new Component("database", "UP", db.get("database") + " at Flyway V" + db.get("flywayVersion")));
            if (!Boolean.TRUE.equals(lifecycle)) warnings.add("Lifecycle tables (V10) are not present: candidates and scan history cannot be stored.");
        } catch (RuntimeException e) {
            components.add(new Component("database", "DOWN", e.getMessage()));
        }

        AutoScanService.Status scan = scanner.status();
        Map<String, Object> lastOk = null;
        try {
            List<Map<String, Object>> r = jdbc.queryForList(
                    "SELECT started_at, completed_at, duration_ms FROM strategies.scan_runs WHERE status = 'COMPLETED' ORDER BY started_at DESC LIMIT 1");
            lastOk = r.isEmpty() ? null : r.getFirst();
        } catch (RuntimeException ignored) {
            // lifecycle tables absent
        }
        if (scan.lastRun() != null && "FAILED".equals(scan.lastRun().status())) warnings.add("Last scan FAILED: " + scan.lastRun().message());

        KillSwitch.State ks = killSwitch.state();
        if (ks.engaged()) warnings.add("Kill switch ENGAGED: " + ks.reason());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("checkedAt", clock.instant());
        out.put("components", components);
        out.put("database", db);
        out.put("scanner", scan);
        out.put("lastSuccessfulScan", lastOk);
        out.put("killSwitch", ks);
        out.put("execution", Map.of("demoOrdersEnabled", execution.demoOrdersEnabled(), "allowedAccounts", execution.allowedAccounts()));
        out.put("warnings", warnings);
        boolean allUp = components.stream().allMatch(c -> "UP".equals(c.status()));
        return ResponseEntity.ok(ApiResponse.success(allUp ? "All components up." : "Some components are not up.", out));
    }

    static Instant now(Clock c) {
        return c.instant();
    }
}
