package com.loriginal.lft.risk;

import com.loriginal.lft.broker.BrokerPosition;
import com.loriginal.lft.broker.SymbolSpec;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Money arithmetic shared by the risk engine and the exposure report. Pure functions.
 *
 * <p>MT5 {@code trade_tick_value_loss} is the loss, in the ACCOUNT currency, for a one-lot position when the price
 * moves {@code trade_tick_size} against it. {@code trade_tick_value} is used only when the loss value is absent.</p>
 */
public final class RiskMath {

    private static final int SCALE = 8;

    private RiskMath() {
    }

    /** Tick value used for loss calculations, or null when neither value is usable. */
    public static BigDecimal tickValueLoss(SymbolSpec s) {
        if (s == null) {
            return null;
        }
        if (s.tradeTickValueLoss() != null) {
            return s.tradeTickValueLoss().signum() > 0 ? s.tradeTickValueLoss() : null;
        }
        return s.tradeTickValue() != null && s.tradeTickValue().signum() > 0 ? s.tradeTickValue() : null;
    }

    /** True when the loss value was taken from the fallback {@code trade_tick_value}. */
    public static boolean usesTickValueFallback(SymbolSpec s) {
        return s != null && s.tradeTickValueLoss() == null && s.tradeTickValue() != null;
    }

    /** Relative tolerance between the fallback {@code trade_tick_value} and the value implied by the spec. */
    static final BigDecimal FALLBACK_TOLERANCE = new BigDecimal("0.02");

    /**
     * Null when the loss tick value can be trusted. When {@code trade_tick_value_loss} is absent the fallback
     * {@code trade_tick_value} is accepted only if it agrees (within 2 %) with the value implied by the contract:
     * {@code tick_size x contract_size} when the profit currency is the account currency, or
     * {@code tick_size x contract_size / mid} when the base currency is the account currency. Any other instrument
     * (cross rates, unknown account currency) cannot be validated and is rejected.
     */
    public static String tickValueFallbackProblem(SymbolSpec s, String accountCurrency) {
        if (s == null || s.tradeTickValueLoss() != null) {
            return null;
        }
        if (s.tradeTickValue() == null || s.tradeTickValue().signum() <= 0) {
            return "trade_tick_value_loss absent and trade_tick_value missing";
        }
        if (s.tradeContractSize() == null || s.tradeContractSize().signum() <= 0 || s.tradeTickSize() == null
                || s.tradeTickSize().signum() <= 0) {
            return "trade_tick_value_loss absent; fallback trade_tick_value cannot be validated (contract/tick size missing)";
        }
        if (blank(accountCurrency) || blank(s.currencyProfit()) || blank(s.currencyBase())) {
            return "trade_tick_value_loss absent; fallback cannot be validated (currency unknown)";
        }
        String acc = accountCurrency.trim().toUpperCase();
        BigDecimal expected;
        if (acc.equals(s.currencyProfit().trim().toUpperCase())) {
            expected = s.tradeTickSize().multiply(s.tradeContractSize());
        } else if (acc.equals(s.currencyBase().trim().toUpperCase()) && s.bid() != null && s.ask() != null
                && s.bid().signum() > 0 && s.ask().signum() > 0) {
            BigDecimal mid = s.bid().add(s.ask()).divide(BigDecimal.valueOf(2), SCALE, RoundingMode.HALF_EVEN);
            expected = s.tradeTickSize().multiply(s.tradeContractSize()).divide(mid, SCALE, RoundingMode.HALF_EVEN);
        } else {
            return "trade_tick_value_loss absent; fallback trade_tick_value cannot be validated for " + s.symbol()
                    + " (neither currency_profit nor currency_base is the account currency " + acc + ")";
        }
        BigDecimal diff = s.tradeTickValue().subtract(expected).abs();
        if (diff.compareTo(expected.multiply(FALLBACK_TOLERANCE)) > 0) {
            return "trade_tick_value_loss absent; fallback trade_tick_value " + fmt(s.tradeTickValue()) + " disagrees with the implied "
                    + fmt(expected.setScale(6, RoundingMode.HALF_EVEN)) + " by more than 2 %";
        }
        return null;
    }

    /**
     * Account-currency value of one unit of the instrument's profit currency, implied by the spec:
     * tick_value / (tick_size x contract_size). Null when it cannot be derived.
     */
    public static BigDecimal profitCurrencyToAccount(SymbolSpec s) {
        if (s == null || s.tradeTickSize() == null || s.tradeTickSize().signum() <= 0 || s.tradeContractSize() == null
                || s.tradeContractSize().signum() <= 0) {
            return null;
        }
        // Exposure conversion requires the profit-side tick value. The loss-side value is
        // deliberately NOT a fallback here: brokers may report different profit/loss values,
        // and using a loss-only value as a conversion rate can misstate notional exposure.
        BigDecimal tv = s.tradeTickValueProfit() != null && s.tradeTickValueProfit().signum() > 0
                ? s.tradeTickValueProfit()
                : s.tradeTickValue() != null && s.tradeTickValue().signum() > 0 ? s.tradeTickValue() : null;
        if (tv == null) {
            return null;
        }
        return tv.divide(s.tradeTickSize().multiply(s.tradeContractSize()), 12, RoundingMode.HALF_EVEN);
    }

    /** Why the spec cannot be used to value risk, or null when it can. */
    public static String riskSpecProblem(SymbolSpec s) {
        if (s == null) {
            return "no instrument spec";
        }
        if (s.tradeTickSize() == null || s.tradeTickSize().signum() <= 0) {
            return "trade_tick_size missing or not positive (" + s.tradeTickSize() + ")";
        }
        if (tickValueLoss(s) == null) {
            return "trade_tick_value_loss/trade_tick_value missing or not positive ("
                    + s.tradeTickValueLoss() + "/" + s.tradeTickValue() + ")";
        }
        if (blank(s.currencyBase()) || blank(s.currencyProfit())) {
            return "currency_base/currency_profit missing (" + s.currencyBase() + "/" + s.currencyProfit() + ")";
        }
        return null;
    }

    /** Money lost per lot when price moves {@code distance} against the position (rounded UP). */
    public static BigDecimal moneyPerLot(BigDecimal distance, SymbolSpec s) {
        return distance.abs().multiply(tickValueLoss(s)).divide(s.tradeTickSize(), SCALE, RoundingMode.UP);
    }

    /**
     * Risk of an open position to its stop, from the open price, in account currency (rounded UP).
     * Zero when the stop already locks in profit. Null when the position has no stop, an unknown side or the spec is unusable.
     */
    public static BigDecimal positionOpenRisk(BrokerPosition p, SymbolSpec s) {
        if (!p.hasStopLoss() || p.priceOpen() == null || p.volume() == null || riskSpecProblem(s) != null) {
            return null;
        }
        BigDecimal adverse;
        if ("BUY".equalsIgnoreCase(p.type())) {
            adverse = p.priceOpen().subtract(p.sl());
        } else if ("SELL".equalsIgnoreCase(p.type())) {
            adverse = p.sl().subtract(p.priceOpen());
        } else {
            return null;
        }
        if (adverse.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        return moneyPerLot(adverse, s).multiply(p.volume()).setScale(4, RoundingMode.UP);
    }

    /** Plain decimal text without trailing zeros. */
    public static String fmt(BigDecimal v) {
        if (v == null) {
            return "null";
        }
        return v.signum() == 0 ? "0" : v.stripTrailingZeros().toPlainString();
    }

    static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
