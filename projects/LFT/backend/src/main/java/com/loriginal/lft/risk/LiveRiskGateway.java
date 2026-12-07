package com.loriginal.lft.risk;

import com.loriginal.lft.broker.BrokerAccount;
import com.loriginal.lft.broker.BrokerDeal;
import com.loriginal.lft.broker.BrokerPosition;
import com.loriginal.lft.broker.BrokerStateProvider;
import com.loriginal.lft.broker.SymbolSpec;
import com.loriginal.lft.risk.api.KillSwitch;
import com.loriginal.lft.risk.api.RiskContext;
import com.loriginal.lft.risk.api.RiskDecision;
import com.loriginal.lft.risk.api.RiskEngine;
import com.loriginal.lft.risk.api.RiskGateway;
import com.loriginal.lft.risk.api.TradeIntent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.loriginal.lft.market.time.BrokerTimeConverter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Live risk gateway: builds a {@link RiskContext} from the broker and the kill switch, then runs the pure engine.
 * Fails closed: any failure to obtain state (or any unexpected exception) yields a REJECTED decision with a failed
 * {@code broker-state} check. Nothing is persisted here and no order is placed.
 *
 * <p>Peak equity is tracked in memory only (it restarts at the current equity after a restart).</p>
 */
@Service
public class LiveRiskGateway implements RiskGateway {

    private static final Logger log = LoggerFactory.getLogger(LiveRiskGateway.class);
    /** Upper bound slack so a PC clock slightly behind the broker does not hide the newest deals. */
    private static final Duration DEALS_END_SLACK = Duration.ofHours(1);

    /** A live quote older than this (by its MT5 tick time) is not used for preparation. */
    public static final Duration MAX_QUOTE_AGE = Duration.ofSeconds(120);

    private final BrokerStateProvider broker;
    private final RiskEngine engine;
    private final KillSwitch killSwitch;
    private final Clock clock;
    private final RiskParameters parameters;
    private final TradeIntentPreparer preparer;
    private final BrokerTimeConverter timeConverter;
    private final Object peakLock = new Object();
    private BigDecimal peakEquity;

    /** Without a broker time converter the quote-age rule is not applied (tests only). */
    public LiveRiskGateway(BrokerStateProvider broker, RiskEngine engine, KillSwitch killSwitch,
                           Clock clock, RiskParameters parameters) {
        this(broker, engine, killSwitch, clock, parameters, null);
    }

    @Autowired
    public LiveRiskGateway(BrokerStateProvider broker, RiskEngine engine, KillSwitch killSwitch,
                           Clock clock, RiskParameters parameters, BrokerTimeConverter timeConverter) {
        this.broker = broker;
        this.engine = engine;
        this.killSwitch = killSwitch;
        this.clock = clock;
        this.parameters = parameters;
        this.preparer = new TradeIntentPreparer(parameters);
        this.timeConverter = timeConverter;
    }

    /**
     * Read the live state, PREPARE the intent against the live quote ({@link TradeIntentPreparer}: take-profit from
     * ask/bid, deviation and maximum stop re-checked), then let the engine validate the prepared intent. The returned
     * decision carries the validated entry, SL and TP; the preparation is the first check.
     */
    @Override
    public RiskDecision evaluate(TradeIntent intent) {
        try {
            RiskContext ctx = buildContext(Set.of(intent.symbol()));
            SymbolSpec spec = ctx.specs().get(intent.symbol());
            TradeIntentPreparer.Preparation prep = timeConverter == null
                    ? preparer.prepare(intent, spec)
                    : preparer.prepare(intent, spec, quoteTimeUtc(spec), ctx.now(), MAX_QUOTE_AGE);
            if (!prep.ready()) {
                List<RiskDecision.RiskCheck> checks = List.of(prep.check(), new RiskDecision.RiskCheck("kill-switch",
                        !ctx.killSwitchEngaged(), ctx.killSwitchEngaged() ? "kill switch is engaged" : "kill switch released"));
                List<String> reasons = checks.stream().filter(c -> !c.passed()).map(c -> c.name() + ": " + c.detail()).toList();
                return new RiskDecision(RiskDecision.Outcome.REJECTED, intent.symbol(), intent.side(), null, null, null, null,
                        ctx.account() == null ? null : ctx.account().currency(), checks, reasons, parameters.asMap(), ctx.now(),
                        prep.entry(), null, null);
            }
            RiskDecision d = engine.evaluate(prep.intent(), ctx);
            List<RiskDecision.RiskCheck> checks = new ArrayList<>();
            checks.add(prep.check());
            checks.addAll(d.checks());
            return new RiskDecision(d.outcome(), d.symbol(), d.side(), d.volume(), d.riskAmount(), d.riskPercent(), d.rewardRisk(),
                    d.accountCurrency(), checks, d.reasons(), d.parameters(), d.evaluatedAt(), d.entryPrice(), d.stopLoss(), d.takeProfit());
        } catch (Exception e) {
            log.warn("Risk evaluation failed closed for {}: {}", intent.symbol(), e.toString());
            return failClosed(intent, e);
        }
    }

    /** UTC time of the spec's last tick, or null when unknown or not convertible. */
    private Instant quoteTimeUtc(SymbolSpec spec) {
        if (spec == null || spec.tickTimeMsc() == null || spec.tickTimeMsc() <= 0) {
            return null;
        }
        try {
            return timeConverter.toUtcMillis(spec.tickTimeMsc());
        } catch (RuntimeException e) {
            log.warn("Tick time {} of {} not convertible: {}", spec.tickTimeMsc(), spec.symbol(), e.getMessage());
            return null;
        }
    }

    /**
     * Read the broker state needed for a decision or an exposure report.
     *
     * @throws RuntimeException on any failure (callers must treat that as "unknown")
     */
    public RiskContext buildContext(Set<String> extraSymbols) {
        Instant now = clock.instant();
        BrokerAccount account = broker.account();
        List<BrokerPosition> positions = broker.positions();

        Set<String> symbols = new java.util.TreeSet<>(extraSymbols);
        positions.forEach(p -> symbols.add(p.symbol()));
        Map<String, SymbolSpec> specs = new LinkedHashMap<>();
        for (String s : symbols) {
            specs.put(s, broker.symbolSpec(s));
        }

        List<BrokerDeal> deals = broker.deals(now.truncatedTo(ChronoUnit.DAYS), now.plus(DEALS_END_SLACK));
        BigDecimal realized = realizedPnl(deals);
        if (account.balance() == null) {
            throw new IllegalStateException("account balance missing");
        }
        BigDecimal dayStart = account.balance().subtract(realized);

        BigDecimal peak = updatePeak(account.equity());
        return new RiskContext(account, specs, positions, realized, dayStart, peak,
                killSwitch.state().engaged(), now);
    }

    /** MT5 non-trading deal types that are trading costs or income and count as realized P/L. */
    static final Set<String> COST_DEAL_TYPES = Set.of("CHARGE", "COMMISSION", "COMMISSION_DAILY", "COMMISSION_MONTHLY",
            "COMMISSION_AGENT_DAILY", "COMMISSION_AGENT_MONTHLY", "INTEREST");

    /**
     * Realized P/L since the UTC day start, in account currency:
     * <ul>
     *   <li>closing trade deals (entry OUT, INOUT, OUT_BY): profit + commission + swap + fee;</li>
     *   <li>opening trade deals (entry IN, type BUY/SELL): commission + fee charged on entry (their profit is 0);</li>
     *   <li>cost deals ({@link #COST_DEAL_TYPES}): profit.</li>
     * </ul>
     * BALANCE, CREDIT, BONUS and CORRECTION deals (deposits, withdrawals, adjustments) are not P/L and are excluded.
     * A missing profit on a counted deal is an error (fail closed), never zero; a missing commission/swap/fee is
     * treated as not charged because MT5 omits zero-valued fields in some builds.
     */
    static BigDecimal realizedPnl(List<BrokerDeal> deals) {
        BigDecimal sum = BigDecimal.ZERO;
        for (BrokerDeal d : deals) {
            String entry = d.entry() == null ? "" : d.entry().toUpperCase();
            String type = d.type() == null ? "" : d.type().toUpperCase();
            boolean trade = type.equals("BUY") || type.equals("SELL");
            if (entry.equals("OUT") || entry.equals("INOUT") || entry.equals("OUT_BY")) {
                if (d.profit() == null) {
                    throw new IllegalStateException("deal " + d.ticket() + " has no profit value");
                }
                sum = sum.add(d.profit()).add(nz(d.commission())).add(nz(d.swap())).add(nz(d.fee()));
            } else if (trade && entry.equals("IN")) {
                sum = sum.add(nz(d.commission())).add(nz(d.fee()));
            } else if (COST_DEAL_TYPES.contains(type)) {
                if (d.profit() == null) {
                    throw new IllegalStateException("cost deal " + d.ticket() + " has no amount");
                }
                sum = sum.add(d.profit());
            }
        }
        return sum;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private BigDecimal updatePeak(BigDecimal equity) {
        if (equity == null) {
            synchronized (peakLock) {
                return peakEquity;
            }
        }
        synchronized (peakLock) {
            if (peakEquity == null || equity.compareTo(peakEquity) > 0) {
                peakEquity = equity;
            }
            return peakEquity;
        }
    }

    private RiskDecision failClosed(TradeIntent intent, Exception e) {
        String msg = "broker state unavailable or unusable: " + e.getClass().getSimpleName()
                + (e.getMessage() == null ? "" : " - " + e.getMessage());
        return new RiskDecision(RiskDecision.Outcome.REJECTED, intent.symbol(), intent.side(), null, null, null, null,
                null, List.of(new RiskDecision.RiskCheck("broker-state", false, msg)),
                List.of("broker-state: " + msg), parameters.asMap(), clock.instant());
    }
}
