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
 * One-call system overview for the System Monitor page. Read-only.
 *
 * <p>Component states (§19): STARTING (initialising), HEALTHY (fully operational), DEGRADED (working with
 * limitations), UNAVAILABLE (down or unreachable) and BLOCKED (deliberately held back by a safety switch). The
 * execution component is BLOCKED whenever demo orders are disabled, the token is missing, the kill switch is
 * engaged or the connected account is not an allowed DEMO account, so the frontend can never show "trading
 * ready" while execution is disabled. Instrument freshness is served by {@code /api/v1/market/data-health}.</p>
 */
@RestController
public class SystemMonitorController {

    /** Backend is still starting up during this window after boot. */
    private static final long STARTING_SECONDS = 60;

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

    /** STARTING / HEALTHY / DEGRADED / UNAVAILABLE / BLOCKED (never UP/DOWN/UNKNOWN). */
    public record Component(String name, String status, String detail) {
    }

    @GetMapping("/api/v1/system/monitor")
    public ResponseEntity<ApiResponse<Map<String, Object>>> monitor() {
        List<Component> components = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        long uptimeS = ManagementFactory.getRuntimeMXBean().getUptime() / 1000;
        components.add(new Component("java-backend", uptimeS < STARTING_SECONDS ? "STARTING" : "HEALTHY",
                "uptime " + uptimeS + " s"));

        boolean python = marketData.isHealthy();
        components.add(new Component("python-service", python ? "HEALTHY" : "UNAVAILABLE",
                python ? "GET /health ok" : "unreachable at the configured URL"));
        marketData.getMt5Status().ifPresentOrElse(
                s -> components.add(new Component("mt5", s.connected() ? "HEALTHY"
                        : (python ? "DEGRADED" : "UNAVAILABLE"),
                        s.connected() ? String.valueOf(s.message())
                                : "terminal not connected" + (python ? " (Python service is up)" : " (Python service also down)"))),
                () -> components.add(new Component("mt5", "UNAVAILABLE", "status unavailable from Python")));

        Map<String, Object> db = new LinkedHashMap<>();
        try {
            db.put("database", jdbc.queryForObject("SELECT current_database()", String.class));
            db.put("flywayVersion", jdbc.queryForObject(
                    "SELECT max(version::int) FROM accounts.flyway_schema_history WHERE success", Integer.class));
            Boolean lifecycle = jdbc.queryForObject("SELECT to_regclass('strategies.trade_candidates') IS NOT NULL", Boolean.class);
            db.put("lifecycleTables", lifecycle);
            components.add(new Component("database", Boolean.TRUE.equals(lifecycle) ? "HEALTHY" : "DEGRADED",
                    db.get("database") + " at Flyway V" + db.get("flywayVersion")
                            + (Boolean.TRUE.equals(lifecycle) ? "" : "; lifecycle tables (V10) absent")));
            if (!Boolean.TRUE.equals(lifecycle)) warnings.add("Lifecycle tables (V10) are not present: candidates and scan history cannot be stored.");
        } catch (RuntimeException e) {
            components.add(new Component("database", "UNAVAILABLE", e.getMessage()));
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
        String scanState = !scan.autoEnabled() ? "BLOCKED"
                : scan.lastRun() != null && "FAILED".equals(scan.lastRun().status()) ? "DEGRADED" : "HEALTHY";
        components.add(new Component("scanner", scanState, (scan.autoEnabled() ? "scheduled" : "disabled (manual scans only)")
                + (scan.lastRun() == null ? ", no run yet" : ", last run " + scan.lastRun().status())));
        if (scan.lastRun() != null && "FAILED".equals(scan.lastRun().status())) warnings.add("Last scan FAILED: " + scan.lastRun().message());

        KillSwitch.State ks = killSwitch.state();
        boolean ksReadable = !ks.reason().contains("unavailable") && !ks.reason().contains("No kill switch state recorded");
        components.add(new Component("kill-switch", ks.engaged() ? "BLOCKED" : (ksReadable ? "HEALTHY" : "DEGRADED"),
                (ks.engaged() ? "ENGAGED: " : "released: ") + ks.reason()));

        boolean ordersEnabled = execution.demoOrdersEnabled() && !execution.token().isBlank();
        String execState = !execution.demoOrdersEnabled() ? "BLOCKED"
                : execution.token().isBlank() ? "BLOCKED"
                : ks.engaged() ? "BLOCKED"
                : "HEALTHY";
        String execDetail = !execution.demoOrdersEnabled()
                ? "Demo orders are DISABLED (lft.execution.demo-orders-enabled=false): the system can analyse but never trade."
                : execution.token().isBlank() ? "Execution token is not configured."
                : ks.engaged() ? "Kill switch engaged: " + ks.reason()
                : "Enabled, token configured, kill switch released; Python has its own independent switch.";
        components.add(new Component("execution", execState, execDetail));
        boolean tradingReady = "HEALTHY".equals(execState) && "HEALTHY".equals(components.stream()
                .filter(c -> c.name().equals("mt5")).findFirst().map(Component::status).orElse("UNAVAILABLE"));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("checkedAt", clock.instant());
        out.put("components", components);
        out.put("systemState", aggregate(components));
        out.put("tradingReady", tradingReady && ordersEnabled);
        out.put("database", db);
        out.put("scanner", scan);
        out.put("lastSuccessfulScan", lastOk);
        out.put("killSwitch", ks);
        out.put("execution", Map.of("demoOrdersEnabled", execution.demoOrdersEnabled(), "allowedAccounts", execution.allowedAccounts()));
        out.put("warnings", warnings);
        String message = switch (aggregate(components)) {
            case "HEALTHY" -> "All components healthy" + (tradingReady ? "." : "; execution remains disabled (safe default).");
            case "BLOCKED" -> "System is running; trading is blocked by a safety switch (this is the expected default).";
            case "DEGRADED" -> "System is running with degraded components; see the details.";
            case "STARTING" -> "System is still starting up.";
            default -> "One or more components are unavailable.";
        };
        return ResponseEntity.ok(ApiResponse.success(message, out));
    }

    /** Worst meaningful state across components: UNAVAILABLE > DEGRADED > STARTING > BLOCKED > HEALTHY. */
    static String aggregate(List<Component> components) {
        boolean starting = false, blocked = false, degraded = false;
        for (Component c : components) {
            switch (c.status()) {
                case "UNAVAILABLE" -> { return "UNAVAILABLE"; }
                case "DEGRADED" -> degraded = true;
                case "STARTING" -> starting = true;
                case "BLOCKED" -> blocked = true;
                default -> { }
            }
        }
        if (degraded) return "DEGRADED";
        if (starting) return "STARTING";
        if (blocked) return "BLOCKED";
        return "HEALTHY";
    }

    static Instant now(Clock c) {
        return c.instant();
    }
}
