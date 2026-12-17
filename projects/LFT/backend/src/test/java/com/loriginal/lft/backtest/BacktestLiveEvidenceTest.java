package com.loriginal.lft.backtest;

import com.loriginal.lft.analytics.service.AnalyticsClient;
import com.loriginal.lft.broker.SymbolSpec;
import com.loriginal.lft.market.dto.PythonCandleDto;
import com.loriginal.lft.market.service.MarketDataClient;
import com.loriginal.lft.market.time.BrokerTimeConverter;
import com.loriginal.lft.risk.DefaultRiskEngine;
import com.loriginal.lft.risk.RiskParameters;
import com.loriginal.lft.risk.api.RiskEngine;
import com.loriginal.lft.strategies.data.PythonIndicatorProvider;
import com.loriginal.lft.strategies.trendpullback.TrendPullbackParameters;
import com.loriginal.lft.strategies.trendpullback.TrendPullbackStrategy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * OPT-IN real-data evidence run. Enabled only when the environment variable {@code LFT_BACKTEST_LIVE=true}.
 *
 * <p>Read-only: MT5 history through the running Python service (GET /candles, POST /analysis/compute, GET
 * /symbols/{s}/spec). No database, no order endpoint, nothing persisted except JSON reports in the temp directory.
 * Optional variables: {@code LFT_BACKTEST_URL} (default http://127.0.0.1:8000), {@code LFT_BACKTEST_SYMBOLS}
 * (comma list), {@code LFT_BACKTEST_FROM}, {@code LFT_BACKTEST_TO} (ISO instants), {@code LFT_BACKTEST_OUT}.</p>
 *
 * <p>The result is a BACKTEST of the real {@link TrendPullbackStrategy} defaults through the real
 * {@link DefaultRiskEngine} defaults. It is not live or demo performance and is not evidence of profitability.</p>
 */
class BacktestLiveEvidenceTest {

    private static final String FIXED_SPEC_NOTE_FX = "FIXED spec (documented approximation): digits 5, tick_size 0.00001, tick_value 1.0 USD, contract 100000, volume 0.01..100 step 0.01";

    @Test
    @EnabledIfEnvironmentVariable(named = "LFT_BACKTEST_LIVE", matches = "true")
    void realHistoryBacktest() throws Exception {
        String url = env("LFT_BACKTEST_URL", "http://127.0.0.1:8000");
        List<String> symbols = Arrays.stream(env("LFT_BACKTEST_SYMBOLS", "EURUSD,GBPUSD,USDJPY,XAUUSD").split(",")).map(String::trim).toList();
        Instant from = Instant.parse(env("LFT_BACKTEST_FROM", "2024-01-01T00:00:00Z"));
        Instant to = Instant.parse(env("LFT_BACKTEST_TO", "2026-12-01T00:00:00Z"));
        Path out = Path.of(env("LFT_BACKTEST_OUT", System.getProperty("java.io.tmpdir")));
        boolean allowApproximateSpecs = Boolean.parseBoolean(env("LFT_BACKTEST_ALLOW_APPROXIMATE_SPECS", "false"));
        BigDecimal commissionPerLotPerSide = new BigDecimal(env("LFT_BACKTEST_COMMISSION_PER_LOT_PER_SIDE", "0"));
        BigDecimal slippagePoints = new BigDecimal(env("LFT_BACKTEST_SLIPPAGE_POINTS", "1"));

        MarketDataClient market = new MarketDataClient(url, 3000, 180_000);
        AnalyticsClient analytics = new AnalyticsClient(url, 3000, 600_000);
        BrokerTimeConverter converter = BrokerTimeConverter.metaQuotesDemo();
        RiskEngine risk = new DefaultRiskEngine(RiskParameters.defaults());
        BacktestEngine engine = new BacktestEngine(new MarketDataHistoricalBarSource(market, converter),
                new PythonIndicatorProvider(analytics), risk);
        TrendPullbackStrategy strategy = new TrendPullbackStrategy(TrendPullbackParameters.defaults());
        JsonMapper mapper = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

        Map<String, SymbolSpec> specs = new LinkedHashMap<>();
        Map<String, String> specSources = new LinkedHashMap<>();
        for (String s : symbols) {
            SymbolSpec live = liveSpec(url, s, mapper);
            if (live != null) {
                specs.put(s, live);
                specSources.put(s, "LIVE Python GET /symbols/" + s + "/spec");
            } else if (allowApproximateSpecs) {
                BigDecimal price = lastClose(market, s);
                specs.put(s, fixedSpec(s, price));
                specSources.put(s, fixedNote(s, price));
            } else {
                throw new IllegalStateException("Live MT5 specification is unavailable or incomplete for " + s
                        + ". Refusing approximate defaults. Set LFT_BACKTEST_ALLOW_APPROXIMATE_SPECS=true only for an exploratory run.");
            }
        }

        StringBuilder md = new StringBuilder();
        md.append("# Real-data BACKTEST evidence (historical simulation, NOT live/demo performance, NOT proof of profitability)\n\n");
        md.append("window requested: ").append(from).append(" .. ").append(to).append("; strategy trend-pullback-v1 defaults; risk engine DefaultRiskEngine(RiskParameters.defaults()); ")
                .append("spreadMode BAR (historical MT5 bar spread), slippage ").append(slippagePoints).append(" points, commission ")
                .append(commissionPerLotPerSide).append(" per lot per side, swap NOT MODELLED, initial balance 10000 USD, one account per row\n\n");
        md.append("| symbol | trades | win % | PF | net % | net USD | maxDD % (closed) | maxDD % (MtM) | H1 coverage | H4 coverage | candidates | risk rejected | sample |\n");
        md.append("|---|---|---|---|---|---|---|---|---|---|---|---|---|\n");
        int reports = 0;
        List<String> errors = new ArrayList<>();
        for (String s : symbols) {
            BacktestParams p = params(List.of(s), from, to, commissionPerLotPerSide, slippagePoints);
            try {
                BacktestReport r = engine.run("live-" + s, Instant.now(), p, strategy, Map.of(s, specs.get(s)), specSources.get(s));
                Files.writeString(out.resolve("backtest_" + s + ".json"), mapper.writeValueAsString(r));
                md.append(row(s, r)).append('\n');
                reports++;
            } catch (BacktestDataException | IllegalArgumentException e) {
                errors.add(s + ": " + e.getMessage());
                md.append("| ").append(s).append(" | ABORTED: ").append(e.getMessage().replace('|', '/')).append(" |\n");
            }
        }
        if (reports > 1) {
            BacktestParams p = params(symbols, from, to, commissionPerLotPerSide, slippagePoints);
            try {
                BacktestReport r = engine.run("live-ALL", Instant.now(), p, strategy, specs, "mixed: see specSources");
                Files.writeString(out.resolve("backtest_ALL.json"), mapper.writeValueAsString(r));
                md.append(row("ALL (one shared account)", r)).append('\n');
            } catch (BacktestDataException | IllegalArgumentException e) {
                errors.add("ALL: " + e.getMessage());
            }
        }
        md.append("\nspec sources:\n");
        specSources.forEach((k, v) -> md.append("- ").append(k).append(": ").append(v).append('\n'));
        if (!errors.isEmpty()) md.append("\nerrors:\n").append(String.join("\n", errors.stream().map(x -> "- " + x).toList())).append('\n');
        Files.writeString(out.resolve("backtest_summary.md"), md.toString());
        assertThat(reports).as("at least one symbol must produce a report; see backtest_summary.md").isGreaterThan(0);
    }

    private static BacktestParams params(List<String> symbols, Instant from, Instant to, BigDecimal commissionPerLotPerSide,
                                         BigDecimal slippagePoints) {
        return new BacktestParams(TrendPullbackStrategy.ID, symbols, from, to, new BigDecimal("10000"), "USD", SpreadMode.BAR, null,
                slippagePoints, commissionPerLotPerSide, null, 300);
    }

    private static String row(String label, BacktestReport r) {
        BacktestReport.Metrics m = r.summary();
        String h1 = coverage(r, "H1"), h4 = coverage(r, "H4");
        return "| " + label + " | " + m.trades() + " | " + m.winRate() + " | " + m.profitFactor() + " | " + m.netReturnPercent() + " | " + m.netProfit()
                + " | " + m.maxDrawdownPercent() + " | " + m.mtmMaxDrawdownPercent() + " | " + h1 + " | " + h4 + " | "
                + r.counts().strategyCandidates() + " | " + r.counts().riskRejected() + " | " + (r.insufficientSample() ? "INSUFFICIENT (<30)" : "n>=30") + " |";
    }

    private static String coverage(BacktestReport r, String tf) {
        StringBuilder sb = new StringBuilder();
        r.coverage().forEach((sym, list) -> list.stream().filter(c -> c.timeframe().equals(tf)).forEach(c -> sb.append(sym).append(' ')
                .append(c.firstBarOpenUtc()).append("..").append(c.lastBarCloseUtc()).append(" ").append(c.bars()).append(" bars, ")
                .append(c.barsInEvaluationWindow()).append(" in window, ").append(c.otherGaps()).append(" non-weekend gaps / ")
                .append(c.missingBarsInOtherGaps()).append(" missing bars; largest=")
                .append(c.largestOtherGaps() == null ? List.of() : c.largestOtherGaps().stream().limit(3)
                        .map(g -> g.fromCloseUtc() + ".." + g.toOpenUtc() + " (" + g.missingBars() + " bars)").toList())
                .append("; zero/missing spread bars=").append(c.zeroOrMissingSpreadBars()).append("; ")));
        return sb.toString();
    }

    private static SymbolSpec liveSpec(String url, String symbol, JsonMapper mapper) {
        try {
            HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).build();
            HttpResponse<String> resp = http.send(HttpRequest.newBuilder(URI.create(url + "/symbols/" + symbol + "/spec")).timeout(Duration.ofSeconds(10)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) return null;
            SymbolSpec s = mapper.readValue(resp.body(), SymbolSpec.class);
            return positive(s.point()) && positive(s.tradeTickSize()) && positive(s.tradeTickValue())
                    && positive(s.tradeContractSize()) && positive(s.volumeMin()) && positive(s.volumeMax())
                    && positive(s.volumeStep()) && s.tradeMode() != null && s.stopsLevel() != null
                    && s.currencyBase() != null && s.currencyProfit() != null ? s : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean positive(BigDecimal value) {
        return value != null && value.signum() > 0;
    }

    private static BigDecimal lastClose(MarketDataClient market, String symbol) {
        List<PythonCandleDto> bars = market.getCandlesByServerTime(symbol, "H1", null, null, 2);
        if (bars.isEmpty()) throw new IllegalStateException("no H1 bars for " + symbol + " to derive a tick value");
        return bars.getFirst().close();
    }

    /** Documented fallback specs, used only when the Python spec endpoint is not available. */
    static SymbolSpec fixedSpec(String symbol, BigDecimal price) {
        BigDecimal vmin = new BigDecimal("0.01"), vmax = new BigDecimal("100"), vstep = new BigDecimal("0.01");
        return switch (symbol) {
            case "XAUUSD" -> new SymbolSpec(symbol, 2, new BigDecimal("0.01"), new BigDecimal("0.01"), BigDecimal.ONE, null, null,
                    new BigDecimal("100"), vmin, vmax, vstep, "XAU", "USD", "XAU", 0, 0, null, "FULL", 1, null, null, null);
            case "USDJPY" -> new SymbolSpec(symbol, 3, new BigDecimal("0.001"), new BigDecimal("0.001"), tickValue("0.001", "100000", price), null, null,
                    new BigDecimal("100000"), vmin, vmax, vstep, "USD", "JPY", "USD", 0, 0, null, "FULL", 1, null, null, null);
            case "USDCHF", "USDCAD" -> new SymbolSpec(symbol, 5, new BigDecimal("0.00001"), new BigDecimal("0.00001"),
                    tickValue("0.00001", "100000", price), null, null, new BigDecimal("100000"), vmin, vmax, vstep, "USD",
                    symbol.substring(3), "USD", 0, 0, null, "FULL", 1, null, null, null);
            default -> new SymbolSpec(symbol, 5, new BigDecimal("0.00001"), new BigDecimal("0.00001"), BigDecimal.ONE, null, null,
                    new BigDecimal("100000"), vmin, vmax, vstep, symbol.substring(0, 3), symbol.substring(3), symbol.substring(0, 3), 0, 0,
                    null, "FULL", 1, null, null, null);
        };
    }

    private static BigDecimal tickValue(String tickSize, String contract, BigDecimal price) {
        return new BigDecimal(tickSize).multiply(new BigDecimal(contract)).divide(price, 8, RoundingMode.HALF_EVEN);
    }

    private static String fixedNote(String symbol, BigDecimal price) {
        return switch (symbol) {
            case "XAUUSD" -> "FIXED spec (documented approximation): digits 2, tick_size 0.01, tick_value 1.0 USD, contract 100, volume 0.01..100 step 0.01";
            case "USDJPY", "USDCHF", "USDCAD" -> "FIXED spec (documented approximation): tick_value = tick_size x 100000 / price, computed ONCE from the latest H1 close "
                    + price + " and held constant over the whole window (real value drifts with the rate); contract 100000, volume 0.01..100 step 0.01";
            default -> FIXED_SPEC_NOTE_FX;
        };
    }

    private static String env(String name, String def) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? def : v;
    }
}
