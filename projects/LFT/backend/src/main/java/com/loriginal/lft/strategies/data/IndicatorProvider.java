package com.loriginal.lft.strategies.data;

import com.loriginal.lft.strategies.engine.Bar;
import com.loriginal.lft.strategies.engine.IndicatorSpec;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Computes indicator series aligned with {@code bars} (same size; null where undefined). */
public interface IndicatorProvider {

    /**
     * @throws IndicatorUnavailableException if the indicators cannot be computed
     */
    Map<String, List<BigDecimal>> compute(String symbol, String timeframe, List<Bar> bars, IndicatorSpec spec);

    /** The indicator service failed or returned an inconsistent response. */
    class IndicatorUnavailableException extends RuntimeException {
        public IndicatorUnavailableException(String message) {
            super(message);
        }

        public IndicatorUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
