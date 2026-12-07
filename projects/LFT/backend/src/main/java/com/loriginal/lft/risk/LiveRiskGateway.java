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
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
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

    private final BrokerStateProvider broker;
    private final RiskEngine engine;
    private final KillSwitch killSwitch;
    private final Clock clock;
    private final RiskParameters parameters;
    private final Object peakLock = new Object();
    private BigDecimal peakEquity;

    public LiveRiskGateway(BrokerStateProvider broker, RiskEngine engine, KillSwitch killSwitch,
                           Clock clock, RiskParameters parameters) {
        this.broker = broker;
        this.engine = engine;
        this.killSwitch = killSwitch;
        this.clock = clock;
        this.parameters = parameters;
    }

    @Override
    public RiskDecision evaluate(TradeIntent intent) {
        try {
            RiskContext ctx = buildContext(Set.of(intent.symbol()));
            return engine.evaluate(intent, ctx);
        } catch (Exception e) {
            log.warn("Risk evaluation failed closed for {}: {}", intent.symbol(), e.toString());
            return failClosed(intent, e);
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

    /** Sum of profit + commission + swap + fee over closing deals (entry OUT, INOUT, OUT_BY). */
    static BigDecimal realizedPnl(List<BrokerDeal> deals) {
        BigDecimal sum = BigDecimal.ZERO;
        for (BrokerDeal d : deals) {
            String entry = d.entry() == null ? "" : d.entry().toUpperCase();
            if (!(entry.equals("OUT") || entry.equals("INOUT") || entry.equals("OUT_BY"))) {
                continue;
            }
            if (d.profit() == null) {
                throw new IllegalStateException("deal " + d.ticket() + " has no profit value");
            }
            sum = sum.add(d.profit()).add(nz(d.commission())).add(nz(d.swap())).add(nz(d.fee()));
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
