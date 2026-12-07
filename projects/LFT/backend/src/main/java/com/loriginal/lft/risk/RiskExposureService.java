package com.loriginal.lft.risk;

import com.loriginal.lft.broker.BrokerPosition;
import com.loriginal.lft.broker.SymbolSpec;
import com.loriginal.lft.risk.api.RiskContext;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Read-only report of current open risk, per-currency exposure, daily P/L and limit utilisation. */
@Service
public class RiskExposureService {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final LiveRiskGateway gateway;
    private final RiskParameters p;

    public RiskExposureService(LiveRiskGateway gateway, RiskParameters parameters) {
        this.gateway = gateway;
        this.p = parameters;
    }

    /** @param openRisk money at risk to the stop from the open price; null when it cannot be valued (see note) */
    public record PositionRisk(long ticket, String symbol, String type, BigDecimal volume, BigDecimal priceOpen,
                               BigDecimal stopLoss, BigDecimal openRisk, BigDecimal openRiskPercent,
                               BigDecimal floatingPnl, String note) {
    }

    /** @param utilisationPercent used / limit x 100, null when the limit or usage is unknown */
    public record LimitUsage(String name, BigDecimal used, BigDecimal limit, String unit, BigDecimal utilisationPercent) {
    }

    public record Exposure(
            Instant evaluatedAt,
            String accountCurrency,
            BigDecimal balance,
            BigDecimal equity,
            BigDecimal dayStartBalance,
            BigDecimal peakEquity,
            boolean killSwitchEngaged,
            int openPositionCount,
            boolean allPositionsValued,
            BigDecimal totalOpenRisk,
            BigDecimal totalOpenRiskPercent,
            Map<String, BigDecimal> openRiskByCurrency,
            Map<String, BigDecimal> openRiskByCurrencyPercent,
            List<PositionRisk> positions,
            BigDecimal realizedPnlToday,
            BigDecimal floatingPnl,
            BigDecimal dailyPnl,
            BigDecimal dailyLoss,
            List<LimitUsage> limits) {
    }

    /** @throws RuntimeException (typically BrokerUnavailableException) when the broker state cannot be read */
    public Exposure exposure() {
        RiskContext ctx = gateway.buildContext(Set.of());
        BigDecimal equity = ctx.account().equity();
        boolean equityOk = equity != null && equity.signum() > 0;

        BigDecimal total = BigDecimal.ZERO;
        BigDecimal floating = BigDecimal.ZERO;
        boolean allValued = true;
        Map<String, BigDecimal> byCurrency = new LinkedHashMap<>();
        List<PositionRisk> rows = new ArrayList<>();
        for (BrokerPosition pos : ctx.openPositions()) {
            SymbolSpec spec = ctx.specs().get(pos.symbol());
            BigDecimal risk = RiskMath.positionOpenRisk(pos, spec);
            String note = null;
            if (risk == null) {
                allValued = false;
                note = !pos.hasStopLoss() ? "no stop loss: risk is unbounded" : "cannot value risk (unusable spec or side)";
            } else {
                total = total.add(risk);
                byCurrency.merge(spec.currencyBase().toUpperCase(), risk, BigDecimal::add);
                byCurrency.merge(spec.currencyProfit().toUpperCase(), risk, BigDecimal::add);
            }
            BigDecimal pnl = nz(pos.profit()).add(nz(pos.swap()));
            floating = floating.add(pnl);
            rows.add(new PositionRisk(pos.ticket(), pos.symbol(), pos.type(), pos.volume(), pos.priceOpen(), pos.sl(),
                    risk, pct(risk, equityOk ? equity : null), pnl, note));
        }
        Map<String, BigDecimal> byCurrencyPct = new LinkedHashMap<>();
        byCurrency.forEach((c, v) -> byCurrencyPct.put(c, pct(v, equityOk ? equity : null)));

        BigDecimal daily = ctx.realizedPnlToday().add(floating);
        BigDecimal dailyLoss = daily.signum() < 0 ? daily.negate() : BigDecimal.ZERO;

        List<LimitUsage> limits = new ArrayList<>();
        limits.add(usage("openPositions", BigDecimal.valueOf(ctx.openPositions().size()),
                BigDecimal.valueOf(p.maxOpenPositions()), "count"));
        BigDecimal aggLimit = equityOk ? equity.multiply(p.maxAggregateOpenRiskPercent()).movePointLeft(2) : null;
        limits.add(usage("aggregateOpenRisk", allValued ? total : null, aggLimit, ctx.account().currency()));
        BigDecimal curLimit = equityOk ? equity.multiply(p.maxCurrencyOpenRiskPercent()).movePointLeft(2) : null;
        byCurrency.forEach((c, v) -> limits.add(usage("currencyOpenRisk:" + c, v, curLimit, ctx.account().currency())));
        BigDecimal dayLimit = ctx.dayStartBalance().signum() > 0
                ? ctx.dayStartBalance().multiply(p.dailyLossLimitPercent()).movePointLeft(2) : null;
        limits.add(usage("dailyLoss", dailyLoss, dayLimit, ctx.account().currency()));
        BigDecimal balance = ctx.account().balance();
        if (balance != null && balance.signum() > 0 && equity != null) {
            BigDecimal dd = balance.subtract(equity).multiply(HUNDRED).divide(balance, 4, RoundingMode.HALF_UP);
            limits.add(usage("floatingDrawdown", dd.max(BigDecimal.ZERO), p.maxFloatingDrawdownPercent(), "%"));
        }
        if (ctx.peakEquity() != null && ctx.peakEquity().signum() > 0 && equity != null) {
            BigDecimal dd = ctx.peakEquity().subtract(equity).multiply(HUNDRED)
                    .divide(ctx.peakEquity(), 4, RoundingMode.HALF_UP);
            limits.add(usage("peakDrawdown", dd.max(BigDecimal.ZERO), p.maxPeakDrawdownPercent(), "%"));
        }

        return new Exposure(ctx.now(), ctx.account().currency(), balance, equity, ctx.dayStartBalance(),
                ctx.peakEquity(), ctx.killSwitchEngaged(), ctx.openPositions().size(), allValued,
                total, pct(total, equityOk ? equity : null), byCurrency, byCurrencyPct, rows,
                ctx.realizedPnlToday(), floating, daily, dailyLoss, limits);
    }

    private static LimitUsage usage(String name, BigDecimal used, BigDecimal limit, String unit) {
        BigDecimal u = used != null && limit != null && limit.signum() > 0
                ? used.multiply(HUNDRED).divide(limit, 2, RoundingMode.HALF_UP) : null;
        return new LimitUsage(name, used, limit, unit, u);
    }

    private static BigDecimal pct(BigDecimal money, BigDecimal equity) {
        return money == null || equity == null ? null
                : money.multiply(HUNDRED).divide(equity, 4, RoundingMode.HALF_UP);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
