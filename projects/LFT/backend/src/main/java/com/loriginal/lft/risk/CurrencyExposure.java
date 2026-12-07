package com.loriginal.lft.risk;

import com.loriginal.lft.broker.SymbolSpec;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.loriginal.lft.risk.RiskMath.fmt;

/**
 * Direction-aware currency exposure of a set of positions. Pure.
 *
 * <p>A position of {@code volume} lots in BASE/QUOTE is LONG {@code volume x contract_size} units of BASE and SHORT the
 * same value of QUOTE (the profit currency); a SELL is the mirror. Each leg carries:</p>
 * <ul>
 *   <li>{@code notional}: the leg value in the ACCOUNT currency = volume x contract x price x (profit-currency to
 *       account rate), the rate implied by the spec as tick_value / (tick_size x contract);</li>
 *   <li>{@code risk}: the position's loss to its stop in the account currency (from {@link RiskMath}).</li>
 * </ul>
 * <p>Concentration: for every leg of the NEW trade, the risk of existing legs in the SAME currency and the SAME direction
 * plus the new risk must stay within the per-currency limit. Opposite-direction legs are reported but give no netting
 * credit (conservative). Any position whose legs cannot be valued makes the whole evaluation "cannot evaluate";
 * nothing missing is treated as zero.</p>
 */
public final class CurrencyExposure {

    public enum Direction { LONG, SHORT }

    public record Leg(String currency, Direction direction, BigDecimal notional, BigDecimal risk, String source) {
    }

    /** Totals of one currency: same-direction risk and the signed net notional (LONG positive). */
    public record Totals(BigDecimal longRisk, BigDecimal shortRisk, BigDecimal netNotional) {
    }

    /** Thrown when a leg cannot be valued; carries the reason. */
    public static final class UnvaluableException extends Exception {
        public UnvaluableException(String message) {
            super(message);
        }
    }

    private CurrencyExposure() {
    }

    /**
     * @param buy    position direction
     * @param volume lots (must be positive)
     * @param price  price used for the notional (current or entry price)
     * @param risk   risk to the stop in account currency (must be known; zero allowed)
     */
    public static List<Leg> legs(String source, boolean buy, BigDecimal volume, BigDecimal price, BigDecimal risk, SymbolSpec s)
            throws UnvaluableException {
        if (s == null) throw new UnvaluableException(source + ": no instrument spec");
        if (RiskMath.blank(s.currencyBase()) || RiskMath.blank(s.currencyProfit())) {
            throw new UnvaluableException(source + ": currency_base/currency_profit missing");
        }
        if (volume == null || volume.signum() <= 0) throw new UnvaluableException(source + ": volume missing or not positive");
        if (price == null || price.signum() <= 0) throw new UnvaluableException(source + ": price missing or not positive");
        if (risk == null) throw new UnvaluableException(source + ": risk to stop unknown");
        BigDecimal rate = RiskMath.profitCurrencyToAccount(s);
        if (rate == null) {
            throw new UnvaluableException(source + ": no conversion rate (needs trade_tick_value, trade_tick_size and trade_contract_size)");
        }
        BigDecimal notional = volume.multiply(s.tradeContractSize()).multiply(price).multiply(rate).setScale(2, RoundingMode.HALF_UP);
        Direction base = buy ? Direction.LONG : Direction.SHORT;
        Direction quote = buy ? Direction.SHORT : Direction.LONG;
        return List.of(new Leg(s.currencyBase().trim().toUpperCase(), base, notional, risk, source),
                new Leg(s.currencyProfit().trim().toUpperCase(), quote, notional, risk, source));
    }

    public static Map<String, Totals> totals(List<Leg> legs) {
        Map<String, BigDecimal[]> acc = new TreeMap<>();
        for (Leg l : legs) {
            BigDecimal[] t = acc.computeIfAbsent(l.currency(), k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
            if (l.direction() == Direction.LONG) {
                t[0] = t[0].add(l.risk());
                t[2] = t[2].add(l.notional());
            } else {
                t[1] = t[1].add(l.risk());
                t[2] = t[2].subtract(l.notional());
            }
        }
        Map<String, Totals> out = new LinkedHashMap<>();
        acc.forEach((c, t) -> out.put(c, new Totals(t[0], t[1], t[2])));
        return out;
    }

    /** Result of the concentration rule for the new trade. */
    public record Result(boolean passed, String detail) {
    }

    public static Result evaluate(List<Leg> existing, List<Leg> newLegs, BigDecimal maxPerCurrency) {
        Map<String, Totals> before = totals(existing);
        List<Leg> all = new ArrayList<>(existing);
        all.addAll(newLegs);
        Map<String, Totals> after = totals(all);
        boolean ok = true;
        StringBuilder sb = new StringBuilder();
        for (Leg n : newLegs) {
            Totals b = before.getOrDefault(n.currency(), new Totals(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
            BigDecimal same = n.direction() == Direction.LONG ? b.longRisk() : b.shortRisk();
            BigDecimal opposite = n.direction() == Direction.LONG ? b.shortRisk() : b.longRisk();
            BigDecimal total = same.add(n.risk());
            boolean legOk = total.compareTo(maxPerCurrency) <= 0;
            ok &= legOk;
            sb.append(n.currency()).append(' ').append(n.direction()).append(": existing same-direction risk=").append(fmt(same))
                    .append(" + new=").append(fmt(n.risk())).append(" = ").append(fmt(total)).append(legOk ? " <= " : " > ")
                    .append(fmt(maxPerCurrency)).append(" (opposite-direction risk ").append(fmt(opposite))
                    .append(" not netted); net notional after=").append(fmt(after.get(n.currency()).netNotional())).append("; ");
        }
        return new Result(ok, sb.toString().trim());
    }
}
