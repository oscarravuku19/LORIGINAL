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
