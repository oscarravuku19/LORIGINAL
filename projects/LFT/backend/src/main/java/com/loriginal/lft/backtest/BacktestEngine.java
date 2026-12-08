package com.loriginal.lft.backtest;

import com.loriginal.lft.backtest.BacktestReport.Counts;
import com.loriginal.lft.backtest.BacktestReport.EquityPoint;
import com.loriginal.lft.backtest.BacktestReport.Gap;
import com.loriginal.lft.backtest.BacktestReport.Metrics;
import com.loriginal.lft.backtest.BacktestReport.RejectedCandidate;
import com.loriginal.lft.backtest.BacktestReport.RiskSummary;
import com.loriginal.lft.backtest.BacktestReport.SeriesCoverage;
import com.loriginal.lft.backtest.BacktestReport.TradeRecord;
import com.loriginal.lft.broker.BrokerAccount;
import com.loriginal.lft.broker.BrokerPosition;
import com.loriginal.lft.broker.SymbolSpec;
import com.loriginal.lft.risk.DefaultRiskEngine;
import com.loriginal.lft.risk.TradeIntentPreparer;
import com.loriginal.lft.risk.api.RiskContext;
import com.loriginal.lft.risk.api.RiskDecision;
import com.loriginal.lft.risk.api.RiskDecision.RiskCheck;
import com.loriginal.lft.risk.api.RiskEngine;
import com.loriginal.lft.risk.api.TradeIntent;
import com.loriginal.lft.strategies.data.IndicatorProvider;
import com.loriginal.lft.strategies.data.IndicatorProvider.IndicatorUnavailableException;
import com.loriginal.lft.strategies.data.LiveMarketSnapshotProvider;
import com.loriginal.lft.strategies.engine.Bar;
import com.loriginal.lft.strategies.engine.DataQuality;
import com.loriginal.lft.strategies.engine.DataStatus;
import com.loriginal.lft.strategies.engine.MarketSnapshot;
import com.loriginal.lft.strategies.engine.Strategy;
import com.loriginal.lft.strategies.engine.StrategyDecision;
import com.loriginal.lft.strategies.engine.StrategyInput;
import com.loriginal.lft.strategies.engine.TimeframeRequirement;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Historical simulation of a {@link Strategy} through the shared {@link RiskEngine}. Stateless: every call to
 * {@link #run} builds its own state, so one engine instance can be shared. Never touches a database, a broker or an
 * order endpoint; all market data comes from the injected {@link HistoricalBarSource}.
 *
 * <h2>Method</h2>
 * <ol>
 *   <li>For each symbol the strategy's {@link Strategy#requirements()} timeframes are loaded for
 *       {@code [from - warm-up, to)} and the indicators are computed ONCE per series.</li>
 *   <li>All signal-timeframe bars of all symbols are replayed in order of their close time T (one shared account).
 *       At each T the strategy sees only bars with {@code closeTime <= T} (trend timeframe too), at most
 *       {@code barsToFetch} of them, quality VALID / INSUFFICIENT / STALE, exactly like the live scanner. A guard
 *       throws if a bar opening or closing after T is ever visible.</li>
 *   <li>A CANDIDATE becomes a {@link TradeIntent}; the {@link RiskEngine} receives a simulated {@link RiskContext}
 *       (account, open positions, UTC-day P/L, peak equity) and a quote of bid = open of the next bar and
 *       ask = bid + spread. APPROVED trades enter at the open of the next bar (BUY at ask + slippage, SELL at
 *       bid - slippage) with the approved volume.</li>
 *   <li>Exits are checked on every later signal-timeframe bar (see assumptions in the report).</li>
 * </ol>
 *
 * <h2>Indicator seeding</h2>
 * Indicators are causal (value at bar i uses bars 0..i only), so slicing the series at T gives no look-ahead. They are
 * seeded at the start of the loaded series (about 1.5 x barsToFetch bars + 7 days before {@code from}), whereas the
 * live scanner seeds them at the start of its own 300/200-bar window. EMA/RSI/ATR values therefore differ slightly
 * (mostly EMA200 on H4) from what the live scanner would have computed at the same time.
 */
public class BacktestEngine {

    private static final MathContext MC = MathContext.DECIMAL64;
    private static final BigDecimal TWO = BigDecimal.valueOf(2);

    static final List<String> ASSUMPTIONS = List.of(
            "Resolution: every bar of the signal timeframe is the finest data used. Intrabar order is unknown: if stop-loss and take-profit are both reachable inside one bar the stop-loss is taken (conservative).",
            "Bar prices are MT5 bid prices. BUY positions are opened at ask (= bar open + spread) and closed at bid; SELL positions are opened at bid and closed at ask (= bar price + spread).",
            "Entry is at the open of the bar after the signal bar, only if that bar opens exactly at the signal bar's close (no weekend/holiday gap); otherwise the candidate is skipped.",
            "Spread comes from the spread field of the bar being filled (spreadMode BAR) or a fixed number of points (FIXED). The MT5 bar spread is a single value per bar, not the tick-by-tick spread.",
            "Slippage (points) is adverse on entry, on stop-loss fills and on time-based market exits; take-profit fills are exact. A stop gapped through is filled at the bar open (no extra slippage).",
            "Exit time: gap exits carry the bar open time, intrabar and time-based exits carry the bar close time (the true intrabar time is unknown). Month statistics use the exit time, session statistics the entry time.",
            "Commission = commissionPerLotPerSide x volume x 2, charged when the trade closes.",
            "Trade preparation (when the risk engine is DefaultRiskEngine): the strategy take-profit is recomputed from the simulated executable entry (BUY ask = next open + spread, SELL bid = next open) by TradeIntentPreparer, exactly as live; deviation and maximum stop are re-checked there and by the risk engine. Rejections are reported with stage PREPARATION.",
            "Swap: when swapPerLotPerNight is supplied, each weekday 21:00 UTC rollover crossed while open charges that amount per lot (Wednesday counts 3 nights); the rates are constants (ASSUMED), real swaps change over time. Without rates swap is NOT MODELLED and the cost data is incomplete.",
            "Broker stop level: the risk engine rejects SL/TP closer than stops_level points to the simulated quote; freeze level is not modelled.",
            "Profit = price difference / trade_tick_size x trade_tick_value (profit or loss variant) x volume, using the spec snapshot in this report. Tick values of cross-currency instruments are constants taken from that snapshot; the real value drifts with the exchange rate, so money amounts of instruments whose profit currency is not the account currency are approximate (risk-based sizing and R multiples use the same constants and stay self-consistent).",
            "No margin / margin-call model, no partial fills, no requotes, no freeze-level behaviour, no trading-hours check beyond the risk engine's session rules.",
            "One shared simulated account (marked DEMO so the risk engine's account checks apply) across all symbols; pending (approved but not yet filled) trades count as open positions for the risk checks.",
            "Positions still open after the last bar are closed at that bar's close (exitReason END_OF_DATA).",
            "Indicators are computed once per series (see class documentation): values differ slightly from the live 300/200-bar window because of EMA/RSI/ATR seeding.",
            "R multiple = net P/L / the risk amount planned by the risk engine for that trade.",
            "MtM drawdown is measured on equity marked at every signal-bar close minus commission; accrued swap is not included in the mark.",
            "Peak-drawdown rule: once the peak drawdown limit is hit the risk engine rejects everything (the shared account stops trading); the summary lists 'peak-drawdown' as the dominant rejection reason.",
            "Percent drawdown = drawdown / running peak equity. 'mtm' drawdown is measured on equity marked to market at every signal-bar close; the other drawdown on the closed-trade equity curve.");

    private final HistoricalBarSource source;
    private final IndicatorProvider indicators;
    private final RiskEngine riskEngine;
    private final TradeIntentPreparer preparer;

    /** Uses the live trade preparation when {@code riskEngine} is a {@link DefaultRiskEngine}; none otherwise (test stubs). */
    public BacktestEngine(HistoricalBarSource source, IndicatorProvider indicators, RiskEngine riskEngine) {
        this(source, indicators, riskEngine, riskEngine instanceof DefaultRiskEngine d ? new TradeIntentPreparer(d.parameters()) : null);
    }

    public BacktestEngine(HistoricalBarSource source, IndicatorProvider indicators, RiskEngine riskEngine, TradeIntentPreparer preparer) {
        this.source = source;
        this.indicators = indicators;
        this.riskEngine = riskEngine;
        this.preparer = preparer;
    }

    /**
     * @param specs      instrument spec per symbol (digits, point, tick size/value, volume limits, ...); bid/ask are ignored
     * @param specSource label recorded in the report ("BROKER", "REQUEST", "TEST FIXTURE", ...)
     * @throws BacktestDataException on any data problem; the run is aborted, nothing is partially reported
     */
    public BacktestReport run(String runId, Instant createdAt, BacktestParams params, Strategy strategy,
                              Map<String, SymbolSpec> specs, String specSource) {
        return new Run(runId, createdAt, params, strategy, specs, specSource).execute();
    }

    // ── price / money helpers ────────────────────────────────────────────────

    static BigDecimal tickValue(SymbolSpec s, boolean profit) {
        BigDecimal v = profit ? s.tradeTickValueProfit() : s.tradeTickValueLoss();
        return v != null && v.signum() > 0 ? v : s.tradeTickValue();
    }

    static BigDecimal money(SymbolSpec s, boolean buy, BigDecimal entry, BigDecimal exit, BigDecimal volume) {
        BigDecimal diff = buy ? exit.subtract(entry) : entry.subtract(exit);
        return diff.divide(s.tradeTickSize(), MC).multiply(tickValue(s, diff.signum() > 0), MC).multiply(volume, MC);
    }

    private static String specProblem(String symbol, SymbolSpec s) {
        if (s == null) return "no instrument spec for " + symbol;
        if (s.point() == null || s.point().signum() <= 0) return symbol + " spec: point missing or not positive";
        if (s.tradeTickSize() == null || s.tradeTickSize().signum() <= 0) return symbol + " spec: trade_tick_size missing or not positive";
        BigDecimal p = tickValue(s, true), l = tickValue(s, false);
        if (p == null || p.signum() <= 0 || l == null || l.signum() <= 0) return symbol + " spec: trade_tick_value missing or not positive";
        return null;
    }

    private static SymbolSpec quoted(SymbolSpec s, BigDecimal bid, BigDecimal ask) {
        Integer spreadPts = ask.subtract(bid).divide(s.point(), 0, RoundingMode.HALF_UP).intValue();
        return new SymbolSpec(s.symbol(), s.digits(), s.point(), s.tradeTickSize(), s.tradeTickValue(), s.tradeTickValueProfit(),
                s.tradeTickValueLoss(), s.tradeContractSize(), s.volumeMin(), s.volumeMax(), s.volumeStep(), s.currencyBase(),
                s.currencyProfit(), s.currencyMargin(), s.stopsLevel(), s.freezeLevel(), spreadPts, s.tradeMode(),
                s.fillingMode(), bid, ask, s.tickTimeMsc());
    }

    // ── coverage ─────────────────────────────────────────────────────────────

    static SeriesCoverage coverageOf(HistoricalSeries hs, long tfSeconds, Instant reqFrom, Instant reqTo, Instant evalFrom) {
        List<Bar> bars = hs.bars();
        int weekend = 0, other = 0, inWindow = 0, zero = 0;
        long missingOther = 0;
        List<Gap> otherGaps = new ArrayList<>();
        for (int i = 0; i < bars.size(); i++) {
            Bar b = bars.get(i);
            if (!b.openTimeUtc().isBefore(evalFrom)) inWindow++;
            Integer sp = hs.spreadPoints().get(i);
            if (sp == null || sp == 0) zero++;
            if (i == 0) continue;
            Bar prev = bars.get(i - 1);
            long gapSeconds = b.openTimeUtc().getEpochSecond() - prev.closeTimeUtc().getEpochSecond();
            if (gapSeconds <= 0) continue;
            if (spansSaturday(prev.closeTimeUtc(), b.openTimeUtc())) {
                weekend++;
            } else {
                other++;
                long missing = gapSeconds / tfSeconds;
                missingOther += missing;
                otherGaps.add(new Gap(prev.closeTimeUtc(), b.openTimeUtc(), missing));
            }
        }
        otherGaps.sort(Comparator.comparingLong(Gap::missingBars).reversed());
        return new SeriesCoverage(hs.timeframe(), reqFrom, reqTo,
                bars.isEmpty() ? null : bars.getFirst().openTimeUtc(), bars.isEmpty() ? null : bars.getLast().closeTimeUtc(),
                bars.size(), inWindow, weekend, other, missingOther,
                List.copyOf(otherGaps.subList(0, Math.min(10, otherGaps.size()))), hs.droppedNotClosed(), zero);
    }

    static boolean spansSaturday(Instant from, Instant to) {
        LocalDate end = to.atZone(ZoneOffset.UTC).toLocalDate();
        for (LocalDate d = from.atZone(ZoneOffset.UTC).toLocalDate(); !d.isAfter(end); d = d.plusDays(1)) {
            if (d.getDayOfWeek() == DayOfWeek.SATURDAY) {
                Instant s = d.atStartOfDay(ZoneOffset.UTC).toInstant();
                if (!s.isBefore(from) && !s.plusSeconds(86_400).isAfter(to)) return true;
            }
        }
        return false;
    }

    // ── per-run state ────────────────────────────────────────────────────────

    private static final class Series {
        final String symbol;
        final String timeframe;
        final long tfSeconds;
        final List<Bar> bars;
        final List<Integer> spreads;
        final List<Instant> firstTickTimes;
        final List<Integer> firstTickSpreads;
        final Map<String, List<BigDecimal>> ind;
        final long[] closeEpoch;

        Series(String symbol, String timeframe, long tfSeconds, HistoricalSeries hs, Map<String, List<BigDecimal>> ind) {
            this.symbol = symbol;
            this.timeframe = timeframe;
            this.tfSeconds = tfSeconds;
            this.bars = hs.bars();
            this.spreads = hs.spreadPoints();
            this.firstTickTimes = hs.firstTickTimeUtc();
            this.firstTickSpreads = hs.firstTickSpreadPoints();
            this.ind = ind;
            this.closeEpoch = new long[bars.size()];
            for (int i = 0; i < closeEpoch.length; i++) closeEpoch[i] = bars.get(i).closeTimeUtc().getEpochSecond();
        }

        /** Number of bars whose close time is {@code <= epoch} (bars are ascending). */
        int closedCount(long epoch) {
            int lo = 0, hi = closeEpoch.length;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (closeEpoch[mid] <= epoch) lo = mid + 1;
                else hi = mid;
            }
            return lo;
        }
    }

    private static final class Position {
        final int ticket;
        final boolean buy;
        final BigDecimal volume, entry, sl, tp, plannedRisk;
        final Instant signalClose, entryTime;
        final int entryIdx;
        final RiskSummary risk;
        int barsHeld;
        BigDecimal spreadCost = BigDecimal.ZERO;
        BigDecimal slippageCost = BigDecimal.ZERO;

        Position(int ticket, boolean buy, BigDecimal volume, BigDecimal entry, BigDecimal sl, BigDecimal tp, BigDecimal plannedRisk,
                 Instant signalClose, Instant entryTime, int entryIdx, RiskSummary risk) {
            this.ticket = ticket;
            this.buy = buy;
            this.volume = volume;
            this.entry = entry;
            this.sl = sl;
            this.tp = tp;
            this.plannedRisk = plannedRisk;
            this.signalClose = signalClose;
            this.entryTime = entryTime;
            this.entryIdx = entryIdx;
            this.risk = risk;
        }
    }

    private record Pending(TradeIntent intent, int barIndex, Instant signalClose, Instant entryTime,
                           BigDecimal spreadPoints) {
    }

    private static final class SymState {
        final String symbol;
        final int order;
        final SymbolSpec spec;
        final Map<String, Series> series = new LinkedHashMap<>();
        Series signal;
        final List<Position> open = new ArrayList<>();
        Pending pending;
        BigDecimal lastClose;
        BigDecimal lastSpreadPoints = BigDecimal.ZERO;
        int lastIdx = -1;

        SymState(String symbol, int order, SymbolSpec spec) {
            this.symbol = symbol;
            this.order = order;
            this.spec = spec;
        }
    }

    private record Event(SymState st, int idx, Instant close) {
    }

    private record ReplayEvent(SymState st, int idx, Instant time, boolean entry) {
    }

    private final class Run {
        final String runId;
        final Instant createdAt;
        final BacktestParams p;
        final Strategy strategy;
        final Map<String, SymbolSpec> specs;
        final String specSource;
        final List<TimeframeRequirement> reqs;

        final List<SymState> states = new ArrayList<>();
        final Map<String, List<SeriesCoverage>> coverage = new LinkedHashMap<>();
        final List<TradeRecord> trades = new ArrayList<>();
        final List<RejectedCandidate> rejected = new ArrayList<>();
        final List<EquityPoint> equityCurve = new ArrayList<>();
        final TreeMap<LocalDate, EquityPoint> daily = new TreeMap<>();
        final List<String> warnings = new ArrayList<>();
        final List<String> errorSamples = new ArrayList<>();
        final Map<String, Integer> dnvByStatus = new TreeMap<>();
        Map<String, Object> riskParameters = Map.of();

        BigDecimal balance;
        BigDecimal dayStartBalance;
        LocalDate curDay;
        BigDecimal equity;
        BigDecimal peakEquity;
        BigDecimal mtmMaxDd = BigDecimal.ZERO;
        BigDecimal mtmMaxDdPct = BigDecimal.ZERO;
        int ticketSeq = 0;

        int evaluated, candidates, noTrade, dataNotValid, errors, riskApproved, riskRejected, noNextBar, fillOutside, endOfData;
        int preparationRejected;

        Run(String runId, Instant createdAt, BacktestParams p, Strategy strategy, Map<String, SymbolSpec> specs, String specSource) {
            this.runId = runId;
            this.createdAt = createdAt;
            this.p = p;
            this.strategy = strategy;
            this.specs = specs;
            this.specSource = specSource;
            this.reqs = strategy.requirements();
            this.balance = p.initialBalance();
            this.dayStartBalance = p.initialBalance();
            this.equity = p.initialBalance();
            this.peakEquity = p.initialBalance();
        }

        BacktestReport execute() {
            boolean hasSignal = reqs.stream().anyMatch(r -> r.timeframe().equals(strategy.signalTimeframe()));
            if (!hasSignal) {
                throw new IllegalArgumentException("strategy " + strategy.id() + " does not require its own signal timeframe "
                        + strategy.signalTimeframe());
            }
            load();
            java.util.PriorityQueue<ReplayEvent> events = new java.util.PriorityQueue<>(
                    Comparator.comparing(ReplayEvent::time)
                            .thenComparing(ReplayEvent::entry)
                            .thenComparingInt(e -> e.st().order));
            for (SymState st : states) {
                Series s = st.signal;
                for (int i = 0; i < s.bars.size(); i++) {
                    Bar b = s.bars.get(i);
                    if (!b.openTimeUtc().isBefore(p.fromUtc()) && !b.closeTimeUtc().isAfter(p.toUtc())) {
                        events.add(new ReplayEvent(st, i, b.closeTimeUtc(), false));
                    }
                }
            }
            if (events.isEmpty()) {
                warnings.add("no completed " + strategy.signalTimeframe() + " bar in the evaluation window: nothing was simulated");
            }
            equityCurve.add(new EquityPoint(p.fromUtc(), p.initialBalance()));

            while (!events.isEmpty()) {
                ReplayEvent first = events.poll();
                Instant t = first.time();
                if (first.entry()) {
                    rollDay(t);
                    processEntry(first.st(), first.idx(), t);
                    continue;
                }

                List<Event> group = new ArrayList<>();
                group.add(new Event(first.st(), first.idx(), t));
                while (!events.isEmpty() && !events.peek().entry() && events.peek().time().equals(t)) {
                    ReplayEvent next = events.poll();
                    group.add(new Event(next.st(), next.idx(), t));
                }
                rollDay(t);
                for (Event e : group) manageBar(e);
                markToMarket(t);
                for (Event e : group) decide(e, t, events);
            }
            closeRemaining();
            return report();
        }

        // ── loading ──────────────────────────────────────────────────────────

        void load() {
            int order = 0;
            for (String symbol : p.symbols()) {
                SymbolSpec spec = specs.get(symbol);
                String problem = specProblem(symbol, spec);
                if (problem != null) throw new IllegalArgumentException(problem);
                SymState st = new SymState(symbol, order++, spec);
                List<SeriesCoverage> cov = new ArrayList<>();
                for (TimeframeRequirement r : reqs) {
                    Long tfs = LiveMarketSnapshotProvider.TF_SECONDS.get(r.timeframe());
                    if (tfs == null) throw new BacktestDataException("timeframe " + r.timeframe() + " is not supported");
                    long warmup = (long) Math.ceil(r.barsToFetch() * (double) tfs * 1.5) + 7L * 86_400L;
                    Instant loadFrom = p.fromUtc().minusSeconds(warmup);
                    HistoricalSeries hs = source.load(symbol, r.timeframe(), loadFrom, p.toUtc());
                    if (hs.bars().isEmpty()) {
                        throw new BacktestDataException("no completed " + r.timeframe() + " bars for " + symbol + " in "
                                + loadFrom + " .. " + p.toUtc() + " (unknown symbol, not enabled on the broker, or no history)");
                    }
                    Map<String, List<BigDecimal>> ind;
                    try {
                        ind = indicators.compute(symbol, r.timeframe(), hs.bars(), r.indicators());
                    } catch (IndicatorUnavailableException e) {
                        throw new BacktestDataException("indicator service failed for " + symbol + " " + r.timeframe() + ": " + e.getMessage(), e);
                    }
                    for (String key : r.indicators().keys()) {
                        List<BigDecimal> series = ind.get(key);
                        if (series == null || series.size() != hs.bars().size()) {
                            throw new BacktestDataException("indicator " + key + " for " + symbol + " " + r.timeframe()
                                    + " does not line up with the " + hs.bars().size() + " bars");
                        }
                    }
                    Series s = new Series(symbol, r.timeframe(), tfs, hs, ind);
                    st.series.put(r.timeframe(), s);
                    cov.add(coverageOf(hs, tfs, loadFrom, p.toUtc(), p.fromUtc()));
                    if (r.timeframe().equals(strategy.signalTimeframe())) st.signal = s;
                }
                coverage.put(symbol, cov);
                states.add(st);
                SeriesCoverage sc = cov.stream().filter(c -> c.timeframe().equals(strategy.signalTimeframe())).findFirst().orElseThrow();
                if (p.spreadMode() == SpreadMode.BAR && sc.bars() > 0 && sc.zeroOrMissingSpreadBars() * 20 > sc.bars()) {
                    String spreadWarning = symbol + ": " + sc.zeroOrMissingSpreadBars() + " of " + sc.bars() + " " + sc.timeframe()
                            + " bars report spread 0 or none";
                    if (p.fixedSpreadPoints() != null && p.fixedSpreadPoints() > 0) {
                        warnings.add(spreadWarning + "; configured fixed fallback of " + p.fixedSpreadPoints()
                                + " points is used for those bars");
                    } else {
                        warnings.add(spreadWarning + "; BAR mode rejects zero/missing spread bars unless a positive fixedSpreadPoints fallback is configured");
                    }
                }
                if (sc.barsInEvaluationWindow() == 0) {
                    warnings.add(symbol + ": no " + sc.timeframe() + " bars inside the evaluation window (history starts at " + sc.firstBarOpenUtc() + ")");
                } else if (sc.firstBarOpenUtc() != null && sc.firstBarOpenUtc().isAfter(loadStartOf(sc))) {
                    warnings.add(symbol + " " + sc.timeframe() + ": broker history starts at " + sc.firstBarOpenUtc()
                            + ", later than the requested " + sc.requestedFromUtc() + " (warm-up/evaluation window shortened)");
                }
                if (sc.otherGaps() > 0) {
                    warnings.add(symbol + " " + sc.timeframe() + ": " + sc.otherGaps() + " non-weekend gap(s), " + sc.missingBarsInOtherGaps()
                            + " missing bars in total (holidays or data holes); see coverage");
                }
            }
        }

        private Instant loadStartOf(SeriesCoverage sc) {
            // a first bar within one timeframe of the requested start is not a shortened history (alignment / weekend)
            return sc.requestedFromUtc().plusSeconds(7L * 86_400L);
        }

        // ── clock-driven bookkeeping ─────────────────────────────────────────

        void rollDay(Instant t) {
            LocalDate day = t.atZone(ZoneOffset.UTC).toLocalDate();
            if (!day.equals(curDay)) {
                curDay = day;
                dayStartBalance = balance;
            }
        }

        BigDecimal commission(BigDecimal volume) {
            return p.commissionPerLotPerSide().multiply(volume).multiply(TWO).setScale(2, RoundingMode.HALF_EVEN);
        }

        BigDecimal markPrice(SymState st, Position pos) {
            return pos.buy ? st.lastClose : st.lastClose.add(st.lastSpreadPoints.multiply(st.spec.point()));
        }

        BigDecimal markPnl(SymState st, Position pos) {
            return money(st.spec, pos.buy, pos.entry, markPrice(st, pos), pos.volume)
                    .subtract(commission(pos.volume)).setScale(2, RoundingMode.HALF_EVEN);
        }

        void markToMarket(Instant t) {
            BigDecimal eq = balance;
            for (SymState st : states) {
                for (Position pos : st.open) eq = eq.add(markPnl(st, pos));
            }
            equity = eq;
            if (eq.compareTo(peakEquity) > 0) peakEquity = eq;
            BigDecimal dd = peakEquity.subtract(eq);
            if (dd.compareTo(mtmMaxDd) > 0) mtmMaxDd = dd;
            if (peakEquity.signum() > 0) {
                BigDecimal pct = dd.multiply(BigDecimal.valueOf(100)).divide(peakEquity, 4, RoundingMode.HALF_EVEN);
                if (pct.compareTo(mtmMaxDdPct) > 0) mtmMaxDdPct = pct;
            }
            daily.put(curDay, new EquityPoint(t, eq.setScale(2, RoundingMode.HALF_EVEN)));
        }

        BigDecimal spreadPoints(Series s, int idx) {
            if (p.spreadMode() == SpreadMode.FIXED) return BigDecimal.valueOf(p.fixedSpreadPoints());
            Integer v = s.spreads.get(idx);
            if (v == null || v == 0) {
                if (p.fixedSpreadPoints() != null && p.fixedSpreadPoints() > 0) {
                    return BigDecimal.valueOf(p.fixedSpreadPoints());
                }
                String problem = v == null ? "has no spread" : "has zero spread";
                throw new BacktestDataException("bar " + s.bars.get(idx).openTimeUtc() + " of " + s.symbol + " " + s.timeframe
                        + " " + problem + " and spreadMode is BAR; zero/missing spread is not treated as free execution "
                        + "(supply a positive fixedSpreadPoints fallback or use FIXED with a positive spread)");
            }
            if (v < 0) {
                throw new BacktestDataException("bar " + s.bars.get(idx).openTimeUtc() + " of " + s.symbol + " has a negative spread " + v);
            }
            return BigDecimal.valueOf(v);
        }

        // ── step A: fills and exits on the bar that just closed ──────────────

        void manageBar(Event e) {
            SymState st = e.st();
            Series s = st.signal;
            Bar bar = s.bars.get(e.idx());
            BigDecimal spPts = spreadPoints(s, e.idx());
            st.lastClose = bar.close();
            st.lastSpreadPoints = spPts;
            st.lastIdx = e.idx();

            for (Iterator<Position> it = st.open.iterator(); it.hasNext(); ) {
                Position pos = it.next();
                if (exitCheck(st, s, e.idx(), pos, bar, spPts)) it.remove();
            }
        }

        void fill(SymState st, Series s, int idx, Pending pd, RiskDecision rd, BigDecimal spPts) {
            Bar bar = s.bars.get(idx);
            BigDecimal point = st.spec.point();
            BigDecimal slip = p.slippagePoints().multiply(point);
            TradeIntent in = pd.intent();
            boolean buy = in.side() == TradeIntent.Side.BUY;
            BigDecimal entry = buy ? bar.open().add(spPts.multiply(point)).add(slip) : bar.open().subtract(slip);
            boolean outside = buy ? entry.compareTo(in.stopLoss()) <= 0 || entry.compareTo(in.takeProfit()) >= 0
                    : entry.compareTo(in.stopLoss()) >= 0 || entry.compareTo(in.takeProfit()) <= 0;
            if (outside) {
                fillOutside++;
                rejected.add(new RejectedCandidate(st.symbol, in.side().name(), pd.signalClose(), in.entryReference(), in.stopLoss(),
                        in.takeProfit(), "FILL", List.of("fill price " + entry.toPlainString() + " is on or beyond the stop-loss/take-profit (SL "
                        + in.stopLoss().toPlainString() + ", TP " + in.takeProfit().toPlainString() + "); trade not opened"), List.of()));
                return;
            }
            BigDecimal planned = rd.riskAmount() != null && rd.riskAmount().signum() > 0 ? rd.riskAmount()
                    : in.stopLoss().subtract(entry).abs().divide(st.spec.tradeTickSize(), MC)
                            .multiply(tickValue(st.spec, false), MC).multiply(rd.volume(), MC);
            Position pos = new Position(++ticketSeq, buy, rd.volume(), entry, in.stopLoss(), in.takeProfit(),
                    planned.setScale(4, RoundingMode.HALF_EVEN), pd.signalClose(), pd.entryTime(), idx, summarise(rd));
            if (buy) pos.spreadCost = priceCost(st.spec, spPts.multiply(point), rd.volume());
            pos.slippageCost = priceCost(st.spec, slip, rd.volume());
            st.open.add(pos);
        }

        /** Account-currency cost of an adverse price move of {@code distance} for {@code volume} lots. */
        BigDecimal priceCost(SymbolSpec spec, BigDecimal distance, BigDecimal volume) {
            if (distance.signum() == 0) return BigDecimal.ZERO;
            return distance.divide(spec.tradeTickSize(), MC).multiply(tickValue(spec, false), MC).multiply(volume, MC)
                    .setScale(2, RoundingMode.HALF_EVEN);
        }

        /** Rollover nights (21:00 UTC Mon-Fri, Wednesday = 3) in (entry, exit]. */
        int swapNights(Instant entry, Instant exit) {
            int nights = 0;
            LocalDate end = exit.atZone(ZoneOffset.UTC).toLocalDate();
            for (LocalDate d = entry.atZone(ZoneOffset.UTC).toLocalDate(); !d.isAfter(end); d = d.plusDays(1)) {
                DayOfWeek dow = d.getDayOfWeek();
                if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) continue;
                Instant roll = d.atTime(21, 0).toInstant(ZoneOffset.UTC);
                if (roll.isAfter(entry) && !roll.isAfter(exit)) nights += dow == DayOfWeek.WEDNESDAY ? 3 : 1;
            }
            return nights;
        }

        /** @return true when the position was closed on this bar */
        boolean exitCheck(SymState st, Series s, int idx, Position pos, Bar bar, BigDecimal spPts) {
            BigDecimal point = st.spec.point();
            BigDecimal sp = spPts.multiply(point);
            BigDecimal slip = p.slippagePoints().multiply(point);
            boolean entryBar = pos.entryIdx == idx;
            BigDecimal price = null;
            Instant time = null;
            String reason = null;
            pos.barsHeld++;

            if (pos.buy) {
                if (!entryBar && bar.open().compareTo(pos.sl) <= 0) {
                    price = bar.open(); time = bar.openTimeUtc(); reason = "SL_GAP";
                } else if (!entryBar && bar.open().compareTo(pos.tp) >= 0) {
                    price = bar.open(); time = bar.openTimeUtc(); reason = "TP_GAP";
                } else if (bar.low().compareTo(pos.sl) <= 0) {
                    price = pos.sl.subtract(slip); time = bar.closeTimeUtc(); reason = "SL";
                } else if (bar.high().compareTo(pos.tp) >= 0) {
                    price = pos.tp; time = bar.closeTimeUtc(); reason = "TP";
                }
            } else {
                BigDecimal askOpen = bar.open().add(sp);
                if (!entryBar && askOpen.compareTo(pos.sl) >= 0) {
                    price = askOpen; time = bar.openTimeUtc(); reason = "SL_GAP";
                } else if (!entryBar && askOpen.compareTo(pos.tp) <= 0) {
                    price = askOpen; time = bar.openTimeUtc(); reason = "TP_GAP";
                } else if (bar.high().add(sp).compareTo(pos.sl) >= 0) {
                    price = pos.sl.add(slip); time = bar.closeTimeUtc(); reason = "SL";
                } else if (bar.low().add(sp).compareTo(pos.tp) <= 0) {
                    price = pos.tp; time = bar.closeTimeUtc(); reason = "TP";
                }
            }
            if (reason == null && p.maxHoldingBars() != null && pos.barsHeld >= p.maxHoldingBars()) {
                price = pos.buy ? bar.close().subtract(slip) : bar.close().add(sp).add(slip);
                time = bar.closeTimeUtc();
                reason = "MAX_HOLD";
            }
            if (reason == null) return false;
            boolean slipped = reason.equals("SL") || reason.equals("MAX_HOLD");
            close(st, pos, price, time, reason, sp, slipped ? slip : BigDecimal.ZERO);
            return true;
        }

        /**
         * @param exitSpread spread (price units) on the exit bar; a SELL pays it on exit
         * @param exitSlip   adverse slippage (price units) applied to this exit
         */
        void close(SymState st, Position pos, BigDecimal exitPrice, Instant exitTime, String reason, BigDecimal exitSpread,
                   BigDecimal exitSlip) {
            BigDecimal gross = money(st.spec, pos.buy, pos.entry, exitPrice, pos.volume).setScale(2, RoundingMode.HALF_EVEN);
            BigDecimal comm = commission(pos.volume);
            BigDecimal swap = BigDecimal.ZERO;
            BacktestParams.SwapRate rate = p.swapPerLotPerNight().get(st.symbol);
            if (rate != null) {
                int nights = swapNights(pos.entryTime, exitTime);
                swap = (pos.buy ? rate.longPerLot() : rate.shortPerLot()).multiply(pos.volume).multiply(BigDecimal.valueOf(nights))
                        .setScale(2, RoundingMode.HALF_EVEN);
            }
            BigDecimal net = gross.subtract(comm).add(swap);
            balance = balance.add(net);
            BigDecimal spreadCost = pos.buy ? pos.spreadCost : priceCost(st.spec, exitSpread, pos.volume);
            BigDecimal slipCost = pos.slippageCost.add(priceCost(st.spec, exitSlip, pos.volume));
            BigDecimal hours = BigDecimal.valueOf(java.time.Duration.between(pos.entryTime, exitTime).toMinutes())
                    .divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_EVEN);
            BigDecimal r = pos.plannedRisk.signum() > 0 ? net.divide(pos.plannedRisk, 4, RoundingMode.HALF_EVEN) : null;
            trades.add(new TradeRecord(trades.size() + 1, st.symbol, pos.buy ? "BUY" : "SELL", pos.signalClose, pos.entryTime, pos.entry,
                    exitTime, exitPrice, pos.volume, pos.sl, pos.tp, reason, pos.barsHeld, gross, comm, net, pos.plannedRisk, r,
                    MetricsCalculator.sessionOf(pos.entryTime), pos.risk, spreadCost, slipCost, swap, hours));
            equityCurve.add(new EquityPoint(exitTime, balance.setScale(2, RoundingMode.HALF_EVEN)));
        }

        void closeRemaining() {
            for (SymState st : states) {
                if (st.open.isEmpty() || st.lastIdx < 0) continue;
                Bar last = st.signal.bars.get(st.lastIdx);
                BigDecimal sp = st.lastSpreadPoints.multiply(st.spec.point());
                for (Position pos : st.open) {
                    BigDecimal price = pos.buy ? last.close() : last.close().add(sp);
                    close(st, pos, price, last.closeTimeUtc(), "END_OF_DATA", sp, BigDecimal.ZERO);
                    endOfData++;
                }
                st.open.clear();
            }
            if (endOfData > 0) {
                warnings.add(endOfData + " position(s) still open after the last bar were closed at that bar's close (END_OF_DATA)");
            }
        }

        // ── step B: decision at the close of the signal bar ──────────────────

        MarketSnapshot snapshot(SymState st, TimeframeRequirement r, Instant t) {
            Series s = st.series.get(r.timeframe());
            int k = s.closedCount(t.getEpochSecond());
            int lo = Math.max(0, k - r.barsToFetch());
            List<Bar> window = new ArrayList<>(s.bars.subList(lo, k));
            for (Bar b : window) {
                if (b.openTimeUtc().isAfter(t) || b.closeTimeUtc().isAfter(t)) {
                    throw new IllegalStateException("LOOK-AHEAD GUARD: " + st.symbol + " " + r.timeframe() + " bar open " + b.openTimeUtc()
                            + " close " + b.closeTimeUtc() + " is not complete at decision time " + t);
                }
            }
            Bar last = window.isEmpty() ? null : window.getLast();
            Instant lastOpen = last != null ? last.openTimeUtc() : null, lastClose = last != null ? last.closeTimeUtc() : null;
            if (window.size() < r.minBars()) {
                return new MarketSnapshot(st.symbol, r.timeframe(), window, Map.of(), new DataQuality(DataStatus.INSUFFICIENT,
                        window.size(), 0, lastOpen, lastClose, t, List.of(window.size() + " completed bars, at least " + r.minBars() + " required")));
            }
            long staleSeconds = s.tfSeconds + p.staleGraceSeconds();
            if (lastClose.isBefore(t.minusSeconds(staleSeconds))) {
                return new MarketSnapshot(st.symbol, r.timeframe(), window, Map.of(), new DataQuality(DataStatus.STALE, window.size(), 0,
                        lastOpen, lastClose, t, List.of("latest completed bar closed at " + lastClose + ", more than " + s.tfSeconds + " s + "
                        + p.staleGraceSeconds() + " s grace before " + t)));
            }
            Map<String, List<BigDecimal>> slices = new LinkedHashMap<>();
            List<String> missing = new ArrayList<>();
            for (String key : r.indicators().keys()) {
                List<BigDecimal> full = s.ind.get(key);
                List<BigDecimal> slice = new ArrayList<>(full.subList(lo, k));
                slices.put(key, slice);
                if (slice.getLast() == null) missing.add(key + " undefined at the latest completed bar");
            }
            DataStatus status = missing.isEmpty() ? DataStatus.VALID : DataStatus.INSUFFICIENT;
            return new MarketSnapshot(st.symbol, r.timeframe(), window, slices,
                    new DataQuality(status, window.size(), 0, lastOpen, lastClose, t, missing));
        }

        void decide(Event e, Instant t, java.util.PriorityQueue<ReplayEvent> events) {
            SymState st = e.st();
            evaluated++;
            Map<String, MarketSnapshot> snaps = new LinkedHashMap<>();
            for (TimeframeRequirement r : reqs) snaps.put(r.timeframe(), snapshot(st, r, t));
            StrategyDecision d;
            try {
                d = strategy.evaluate(new StrategyInput(st.symbol, snaps, t));
            } catch (RuntimeException ex) {
                errors++;
                if (errorSamples.size() < 10) errorSamples.add(st.symbol + " @ " + t + ": " + ex);
                return;
            }
            switch (d.status()) {
                case NO_TRADE -> noTrade++;
                case ERROR -> errors++;
                case DATA_NOT_VALID -> {
                    dataNotValid++;
                    snaps.values().stream().map(m -> m.quality().status()).filter(x -> x != DataStatus.VALID).distinct()
                            .forEach(x -> dnvByStatus.merge(x.name(), 1, Integer::sum));
                }
                case CANDIDATE -> candidate(e, t, d, events);
            }
        }

        void candidate(Event e, Instant t, StrategyDecision d, java.util.PriorityQueue<ReplayEvent> events) {
            SymState st = e.st();
            candidates++;
            String side = d.direction().name();
            if (d.direction() == StrategyDecision.Direction.NONE || d.entryReference() == null || d.stopLoss() == null
                    || d.takeProfit() == null) {
                rejected.add(new RejectedCandidate(st.symbol, side, t, d.entryReference(), d.stopLoss(), d.takeProfit(), "INVALID_CANDIDATE",
                        List.of("candidate without direction, entry reference, stop-loss or take-profit"), List.of()));
                return;
            }
            Series s = st.signal;
            int ni = e.idx() + 1;
            if (ni >= s.bars.size() || !s.bars.get(ni).openTimeUtc().equals(t)) {
                noNextBar++;
                rejected.add(new RejectedCandidate(st.symbol, side, t, d.entryReference(), d.stopLoss(), d.takeProfit(), "NO_NEXT_BAR",
                        List.of("no contiguous " + s.timeframe + " bar opens at signal close " + t), List.of()));
                return;
            }
            if (st.pending != null) {
                rejected.add(new RejectedCandidate(st.symbol, side, t, d.entryReference(), d.stopLoss(), d.takeProfit(), "PENDING",
                        List.of("another entry is already awaiting its first executable quote"), List.of()));
                return;
            }

            Bar next = s.bars.get(ni);
            Instant entryTime;
            BigDecimal entrySpread;
            if (p.spreadMode() == SpreadMode.FIXED) {
                entryTime = next.openTimeUtc();
                entrySpread = BigDecimal.valueOf(p.fixedSpreadPoints());
            } else {
                entryTime = s.firstTickTimes.get(ni);
                Integer firstSpread = s.firstTickSpreads.get(ni);
                // Synthetic fixtures deliberately have no tick feed. Production sources must never
                // substitute a candle's later spread for a missing first-tick quote.
                if (entryTime == null && "TEST FIXTURE".equalsIgnoreCase(specSource)) {
                    entryTime = next.openTimeUtc();
                    firstSpread = s.spreads.get(ni);
                }
                if (entryTime == null || firstSpread == null || firstSpread <= 0) {
                    rejected.add(new RejectedCandidate(st.symbol, side, t, d.entryReference(), d.stopLoss(), d.takeProfit(),
                            "SPREAD_DATA", List.of("no valid stored first-tick timestamp and positive spread for entry bar "
                            + next.openTimeUtc() + "; BAR mode fails closed"), List.of()));
                    return;
                }
                if (entryTime.isBefore(next.openTimeUtc()) || !entryTime.isBefore(next.closeTimeUtc()) || entryTime.isBefore(t)) {
                    rejected.add(new RejectedCandidate(st.symbol, side, t, d.entryReference(), d.stopLoss(), d.takeProfit(),
                            "SPREAD_DATA", List.of("first-tick quote timestamp " + entryTime + " is outside the entry bar or precedes signal close"),
                            List.of()));
                    return;
                }
                entrySpread = BigDecimal.valueOf(firstSpread);
            }

            TradeIntent.Side sd = d.direction() == StrategyDecision.Direction.BUY ? TradeIntent.Side.BUY : TradeIntent.Side.SELL;
            TradeIntent intent = new TradeIntent(strategy.id(), strategy.version(), st.symbol + "@" + t, st.symbol, sd,
                    d.entryReference(), d.stopLoss(), d.takeProfit(), t,
                    d.indicators() == null ? null : d.indicators().get(com.loriginal.lft.risk.TradeIntents.REWARD_RISK_TARGET_KEY),
                    d.indicators() == null ? null : d.indicators().get(com.loriginal.lft.risk.TradeIntents.MAX_STOP_DISTANCE_KEY));

            Pending pending = new Pending(intent, ni, t, entryTime, entrySpread);
            st.pending = pending;
            events.add(new ReplayEvent(st, ni, entryTime, true));
        }

        void processEntry(SymState st, int idx, Instant t) {
            Pending pd = st.pending;
            if (pd == null || pd.barIndex() != idx || !pd.entryTime().equals(t)) {
                throw new IllegalStateException("entry event has no matching pending intent for " + st.symbol + " at " + t);
            }
            st.pending = null;
            Series s = st.signal;
            Bar bar = s.bars.get(idx);
            BigDecimal bid = bar.open();
            BigDecimal ask = bid.add(pd.spreadPoints().multiply(st.spec.point()));
            TradeIntent intent = pd.intent();

            if (preparer != null) {
                TradeIntentPreparer.Preparation prep = preparer.prepare(intent, quoted(st.spec, bid, ask));
                if (!prep.ready()) {
                    preparationRejected++;
                    rejected.add(new RejectedCandidate(st.symbol, intent.side().name(), pd.signalClose(), intent.entryReference(),
                            intent.stopLoss(), intent.takeProfit(), "PREPARATION",
                            List.of(prep.check().detail()), List.of(TradeIntentPreparer.CHECK)));
                    return;
                }
                intent = prep.intent();
                pd = new Pending(intent, idx, pd.signalClose(), t, pd.spreadPoints());
            }

            RiskContext ctx = riskContext(st, bid, ask, t);
            RiskDecision rd = riskEngine.evaluate(intent, ctx);
            if (riskParameters.isEmpty() && rd.parameters() != null) riskParameters = rd.parameters();
            boolean ok = rd.approved() && rd.volume() != null && rd.volume().signum() > 0;
            if (!ok) {
                riskRejected++;
                List<String> reasons = new ArrayList<>(rd.reasons());
                if (rd.approved()) reasons.add("approved without a positive volume");
                rejected.add(new RejectedCandidate(st.symbol, intent.side().name(), pd.signalClose(), intent.entryReference(),
                        intent.stopLoss(), intent.takeProfit(), "RISK", reasons, failedChecks(rd)));
                return;
            }
            riskApproved++;
            fill(st, s, idx, pd, rd, pd.spreadPoints());
        }

        RiskContext riskContext(SymState target, BigDecimal bid, BigDecimal ask, Instant t) {
            BigDecimal contextEquity = balance;
            for (SymState x : states) {
                for (Position pos : x.open) {
                    BigDecimal mark = x == target ? (pos.buy ? bid : ask) : markPrice(x, pos);
                    contextEquity = contextEquity.add(money(x.spec, pos.buy, pos.entry, mark, pos.volume)
                            .subtract(commission(pos.volume)).setScale(2, RoundingMode.HALF_EVEN));
                }
            }
            BrokerAccount acct = new BrokerAccount(0, "LFT-BACKTEST", "LFT backtest simulation (not a broker)", p.accountCurrency(),
                    balance, contextEquity, BigDecimal.ZERO, contextEquity, null, 100, "DEMO", true, true);
            Map<String, SymbolSpec> quotes = new LinkedHashMap<>();
            List<BrokerPosition> positions = new ArrayList<>();
            int pendingTicket = 0;
            for (SymState x : states) {
                if (x == target) {
                    quotes.put(x.symbol, quoted(x.spec, bid, ask));
                } else if (x.lastClose != null) {
                    quotes.put(x.symbol, quoted(x.spec, x.lastClose, x.lastClose.add(x.lastSpreadPoints.multiply(x.spec.point()))));
                } else {
                    quotes.put(x.symbol, x.spec);
                }
                for (Position pos : x.open) {
                    positions.add(new BrokerPosition(pos.ticket, pos.ticket, x.symbol, pos.buy ? "BUY" : "SELL", pos.volume, pos.entry,
                            pos.sl, pos.tp, markPrice(x, pos), markPnl(x, pos), BigDecimal.ZERO, pos.entryTime.getEpochSecond(), null, 0,
                            "BACKTEST"));
                }
                if (x.pending != null) {
                    TradeIntent in = x.pending.intent();
                    positions.add(new BrokerPosition(--pendingTicket, pendingTicket, x.symbol, in.side().name(), x.pending.decision().volume(),
                            in.entryReference(), in.stopLoss(), in.takeProfit(), in.entryReference(), BigDecimal.ZERO, BigDecimal.ZERO,
                            t.getEpochSecond(), null, 0, "BACKTEST-PENDING"));
                }
            }
            return new RiskContext(acct, quotes, positions, balance.subtract(dayStartBalance), dayStartBalance,
                    peakEquity.max(contextEquity), false, t);
        }

        List<String> failedChecks(RiskDecision rd) {
            return rd.checks().stream().filter(c -> !c.passed()).map(RiskCheck::name).toList();
        }

        RiskSummary summarise(RiskDecision rd) {
            return new RiskSummary(rd.outcome().name(), rd.volume(), rd.riskAmount(), rd.riskPercent(), rd.rewardRisk(),
                    failedChecks(rd), rd.reasons());
        }

        // ── report ───────────────────────────────────────────────────────────

        BacktestReport report() {
            Metrics summary = MetricsCalculator.compute(trades, p.initialBalance())
                    .withMtm(mtmMaxDd.setScale(2, RoundingMode.HALF_EVEN), mtmMaxDdPct.setScale(4, RoundingMode.HALF_EVEN));
            List<String> warn = new ArrayList<>(warnings);
            if (!errorSamples.isEmpty()) {
                warn.add(errors + " strategy evaluation(s) failed with an exception and were counted as ERROR; first: " + errorSamples.getFirst());
            }
            if (summary.insufficientSample()) {
                warn.add("only " + trades.size() + " trades (< " + MetricsCalculator.MIN_SAMPLE + "): the sample is too small for any statistical conclusion");
            }
            boolean swapMissing = p.symbols().stream().anyMatch(s -> p.swapPerLotPerNight().get(s) == null);
            if (swapMissing) {
                warn.add("INCOMPLETE COST DATA: no swap rates for "
                        + p.symbols().stream().filter(s -> p.swapPerLotPerNight().get(s) == null).toList()
                        + "; swap is NOT MODELLED and the net results are optimistic by the (usually negative) real swap");
            }
            Map<String, String> costModel = new TreeMap<>();
            costModel.put("spread", p.spreadMode() == SpreadMode.BAR
                    ? "BAR (MT5 per-bar spread; " + countZeroSpread() + " bar(s) had 0/missing spread)" : "FIXED " + p.fixedSpreadPoints() + " points");
            costModel.put("slippage", p.slippagePoints().toPlainString() + " point(s), adverse on entry, SL and market exits");
            costModel.put("commission", p.commissionPerLotPerSide().toPlainString() + " per lot per side (both sides)");
            costModel.put("swap", swapMissing ? "NOT MODELLED (no rates supplied)" : "ASSUMED per-lot nightly rates, Wednesday x3");
            costModel.put("complete", String.valueOf(!swapMissing));
            Counts counts = new Counts(evaluated, candidates, noTrade, dataNotValid, new TreeMap<>(dnvByStatus), errors, riskApproved,
                    riskRejected, noNextBar, fillOutside, trades.size(), endOfData);
            Map<String, SymbolSpec> specSnapshot = new LinkedHashMap<>();
            for (String sym : p.symbols()) specSnapshot.put(sym, specs.get(sym));
            List<EquityPoint> dailyCurve = new ArrayList<>(daily.values());
            return new BacktestReport(runId, BacktestReport.RESULT_TYPE, BacktestReport.DISCLAIMER, createdAt, strategy.id(), strategy.name(),
                    strategy.version(), strategy.signalTimeframe(), strategy.parameters(), p, riskEngine.getClass().getSimpleName(),
                    riskParameters, specSource, Collections.unmodifiableMap(specSnapshot), summary, summary.insufficientSample(),
                    MetricsCalculator.groupBy(trades, p.initialBalance(), TradeRecord::symbol),
                    MetricsCalculator.groupBy(trades, p.initialBalance(), TradeRecord::session),
                    MetricsCalculator.groupBy(trades, p.initialBalance(), t -> MetricsCalculator.monthOf(t.exitTimeUtc())),
                    List.copyOf(equityCurve), List.copyOf(dailyCurve), coverage, counts, List.copyOf(trades), List.copyOf(rejected),
                    ASSUMPTIONS, List.copyOf(warn),
                    MetricsCalculator.groupBy(trades, p.initialBalance(), TradeRecord::side),
                    costSummary(), Collections.unmodifiableMap(costModel), Collections.unmodifiableMap(rejectionReasons()));
        }

        private int countZeroSpread() {
            int n = 0;
            for (List<SeriesCoverage> l : coverage.values()) {
                n += l.stream().filter(c -> c.timeframe().equals(strategy.signalTimeframe())).mapToInt(SeriesCoverage::zeroOrMissingSpreadBars).sum();
            }
            return n;
        }

        BacktestReport.CostSummary costSummary() {
            BigDecimal spread = BigDecimal.ZERO, comm = BigDecimal.ZERO, swap = BigDecimal.ZERO, slip = BigDecimal.ZERO;
            BigDecimal hours = BigDecimal.ZERO, rr = BigDecimal.ZERO;
            int n = 0;
            for (TradeRecord t : trades) {
                spread = spread.add(t.spreadCost());
                comm = comm.add(t.commission());
                swap = swap.add(t.swap());
                slip = slip.add(t.slippageCost());
                hours = hours.add(t.holdingHours());
                if (t.risk() != null && t.risk().rewardRisk() != null) rr = rr.add(t.risk().rewardRisk());
                n++;
            }
            boolean complete = p.symbols().stream().allMatch(s -> p.swapPerLotPerNight().get(s) != null);
            return new BacktestReport.CostSummary(spread.setScale(2, RoundingMode.HALF_EVEN), comm.setScale(2, RoundingMode.HALF_EVEN),
                    swap.setScale(2, RoundingMode.HALF_EVEN), slip.setScale(2, RoundingMode.HALF_EVEN),
                    spread.add(comm).add(swap).add(slip).setScale(2, RoundingMode.HALF_EVEN),
                    n == 0 ? null : hours.divide(BigDecimal.valueOf(n), 2, RoundingMode.HALF_EVEN),
                    n == 0 ? null : rr.divide(BigDecimal.valueOf(n), 4, RoundingMode.HALF_EVEN), complete);
        }

        /** Rejection counts by stage and (for RISK) by failed check. */
        Map<String, Integer> rejectionReasons() {
            Map<String, Integer> m = new TreeMap<>();
            for (RejectedCandidate r : rejected) {
                m.merge(r.stage(), 1, Integer::sum);
                for (String c : r.failedChecks()) m.merge(r.stage() + ":" + c, 1, Integer::sum);
            }
            return m;
        }
    }
}
