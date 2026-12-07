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
            "Profit = price difference / trade_tick_size x trade_tick_value (profit or loss variant) x volume, using the spec snapshot in this report. Tick values of cross-currency instruments are constants taken from that snapshot; the real value drifts with the exchange rate, so money amounts of instruments whose profit currency is not the account currency are approximate (risk-based sizing and R multiples use the same constants and stay self-consistent).",
            "No swap, no margin / margin-call model, no partial fills, no requotes, no stop-level/freeze-level behaviour, no trading-hours check beyond the risk engine's session rules.",
            "One shared simulated account (marked DEMO so the risk engine's account checks apply) across all symbols; pending (approved but not yet filled) trades count as open positions for the risk checks.",
            "Positions still open after the last bar are closed at that bar's close (exitReason END_OF_DATA).",
            "Indicators are computed once per series (see class documentation): values differ slightly from the live 300/200-bar window because of EMA/RSI/ATR seeding.",
            "R multiple = net P/L / the risk amount planned by the risk engine for that trade.",
            "Percent drawdown = drawdown / running peak equity. 'mtm' drawdown is measured on equity marked to market at every signal-bar close; the other drawdown on the closed-trade equity curve.");

    private final HistoricalBarSource source;
    private final IndicatorProvider indicators;
    private final RiskEngine riskEngine;

    public BacktestEngine(HistoricalBarSource source, IndicatorProvider indicators, RiskEngine riskEngine) {
        this.source = source;
        this.indicators = indicators;
        this.riskEngine = riskEngine;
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
        final Map<String, List<BigDecimal>> ind;
        final long[] closeEpoch;

        Series(String symbol, String timeframe, long tfSeconds, HistoricalSeries hs, Map<String, List<BigDecimal>> ind) {
            this.symbol = symbol;
            this.timeframe = timeframe;
            this.tfSeconds = tfSeconds;
            this.bars = hs.bars();
            this.spreads = hs.spreadPoints();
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

    private record Pending(TradeIntent intent, RiskDecision decision, int barIndex, Instant signalClose) {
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
            List<Event> events = new ArrayList<>();
            for (SymState st : states) {
                Series s = st.signal;
                for (int i = 0; i < s.bars.size(); i++) {
                    Bar b = s.bars.get(i);
                    if (!b.openTimeUtc().isBefore(p.fromUtc()) && !b.closeTimeUtc().isAfter(p.toUtc())) {
                        events.add(new Event(st, i, b.closeTimeUtc()));
                    }
                }
            }
            events.sort(Comparator.comparing(Event::close).thenComparingInt(e -> e.st().order));
            if (events.isEmpty()) {
                warnings.add("no completed " + strategy.signalTimeframe() + " bar in the evaluation window: nothing was simulated");
            }
            equityCurve.add(new EquityPoint(p.fromUtc(), p.initialBalance()));

            int gi = 0;
            while (gi < events.size()) {
                Instant t = events.get(gi).close();
                int gj = gi;
                while (gj < events.size() && events.get(gj).close().equals(t)) gj++;
                List<Event> group = events.subList(gi, gj);
                rollDay(t);
                for (Event e : group) manageBar(e);
                markToMarket(t);
                for (Event e : group) decide(e, t);
                gi = gj;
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
                    warnings.add(symbol + ": " + sc.zeroOrMissingSpreadBars() + " of " + sc.bars() + " " + sc.timeframe()
                            + " bars report spread 0 or none; simulated spread cost is understated for those bars (consider spreadMode FIXED)");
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
            if (v == null) {
                if (p.fixedSpreadPoints() != null) return BigDecimal.valueOf(p.fixedSpreadPoints());
                throw new BacktestDataException("bar " + s.bars.get(idx).openTimeUtc() + " of " + s.symbol + " " + s.timeframe
                        + " has no spread and spreadMode is BAR (supply fixedSpreadPoints as the fallback or use FIXED)");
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

            if (st.pending != null) {
                Pending pd = st.pending;
                st.pending = null;
                if (pd.barIndex() != e.idx()) {
                    throw new IllegalStateException("pending entry for bar " + pd.barIndex() + " met bar " + e.idx());
                }
                fill(st, s, e.idx(), pd, spPts);
            }
            for (Iterator<Position> it = st.open.iterator(); it.hasNext(); ) {
                Position pos = it.next();
                if (exitCheck(st, s, e.idx(), pos, bar, spPts)) it.remove();
            }
        }

        void fill(SymState st, Series s, int idx, Pending pd, BigDecimal spPts) {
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
            RiskDecision rd = pd.decision();
            BigDecimal planned = rd.riskAmount() != null && rd.riskAmount().signum() > 0 ? rd.riskAmount()
                    : in.stopLoss().subtract(entry).abs().divide(st.spec.tradeTickSize(), MC)
                            .multiply(tickValue(st.spec, false), MC).multiply(rd.volume(), MC);
            Position pos = new Position(++ticketSeq, buy, rd.volume(), entry, in.stopLoss(), in.takeProfit(),
                    planned.setScale(4, RoundingMode.HALF_EVEN), pd.signalClose(), bar.openTimeUtc(), idx, summarise(rd));
            st.open.add(pos);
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
            close(st, pos, price, time, reason);
            return true;
        }

        void close(SymState st, Position pos, BigDecimal exitPrice, Instant exitTime, String reason) {
            BigDecimal gross = money(st.spec, pos.buy, pos.entry, exitPrice, pos.volume).setScale(2, RoundingMode.HALF_EVEN);
            BigDecimal comm = commission(pos.volume);
            BigDecimal net = gross.subtract(comm);
            balance = balance.add(net);
            BigDecimal r = pos.plannedRisk.signum() > 0 ? net.divide(pos.plannedRisk, 4, RoundingMode.HALF_EVEN) : null;
            trades.add(new TradeRecord(trades.size() + 1, st.symbol, pos.buy ? "BUY" : "SELL", pos.signalClose, pos.entryTime, pos.entry,
                    exitTime, exitPrice, pos.volume, pos.sl, pos.tp, reason, pos.barsHeld, gross, comm, net, pos.plannedRisk, r,
                    MetricsCalculator.sessionOf(pos.entryTime), pos.risk));
            equityCurve.add(new EquityPoint(exitTime, balance.setScale(2, RoundingMode.HALF_EVEN)));
        }

        void closeRemaining() {
            for (SymState st : states) {
                if (st.open.isEmpty() || st.lastIdx < 0) continue;
                Bar last = st.signal.bars.get(st.lastIdx);
                for (Position pos : st.open) {
                    BigDecimal price = pos.buy ? last.close() : last.close().add(st.lastSpreadPoints.multiply(st.spec.point()));
                    close(st, pos, price, last.closeTimeUtc(), "END_OF_DATA");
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

        void decide(Event e, Instant t) {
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
                case CANDIDATE -> candidate(e, t, d);
            }
        }

        void candidate(Event e, Instant t, StrategyDecision d) {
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
                        List.of("no " + s.timeframe + " bar opens at " + t + " (weekend/holiday gap or end of data), so no entry price exists"),
                        List.of()));
                return;
            }
            Bar next = s.bars.get(ni);
            BigDecimal bid = next.open();
            BigDecimal ask = bid.add(spreadPoints(s, ni).multiply(st.spec.point()));
            TradeIntent.Side sd = d.direction() == StrategyDecision.Direction.BUY ? TradeIntent.Side.BUY : TradeIntent.Side.SELL;
            TradeIntent intent = new TradeIntent(strategy.id(), strategy.version(), st.symbol + "@" + t, st.symbol, sd,
                    d.entryReference(), d.stopLoss(), d.takeProfit(), t);

            RiskContext ctx = riskContext(st, bid, ask, t);
            RiskDecision rd = riskEngine.evaluate(intent, ctx);
            if (riskParameters.isEmpty() && rd.parameters() != null) riskParameters = rd.parameters();
            boolean ok = rd.approved() && rd.volume() != null && rd.volume().signum() > 0;
            if (!ok) {
                riskRejected++;
                List<String> reasons = new ArrayList<>(rd.reasons());
                if (rd.approved()) reasons.add("approved without a positive volume");
                rejected.add(new RejectedCandidate(st.symbol, side, t, d.entryReference(), d.stopLoss(), d.takeProfit(), "RISK", reasons,
                        failedChecks(rd)));
                return;
            }
            riskApproved++;
            st.pending = new Pending(intent, rd, ni, t);
        }

        RiskContext riskContext(SymState target, BigDecimal bid, BigDecimal ask, Instant t) {
            BrokerAccount acct = new BrokerAccount(0, "LFT-BACKTEST", "LFT backtest simulation (not a broker)", p.accountCurrency(),
                    balance, equity, BigDecimal.ZERO, equity, null, 100, "DEMO", true, true);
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
            return new RiskContext(acct, quotes, positions, balance.subtract(dayStartBalance), dayStartBalance, peakEquity, false, t);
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
                    ASSUMPTIONS, List.copyOf(warn));
        }
    }
}
