package com.loriginal.lft.strategies.engine;

import java.util.List;
import java.util.Map;

/**
 * A pluggable, deterministic strategy. Implementations are pure: the same {@link StrategyInput}
 * always yields the same {@link StrategyDecision}. They never fetch data, never persist and never
 * place orders. New strategies are added as Spring beans implementing this interface; the scanner
 * discovers them by {@link #id()}.
 */
public interface Strategy {

    /** Stable identifier used in the API, e.g. "trend-pullback-v1". */
    String id();

    String name();

    String version();

    String description();

    /** Timeframe whose completed bar drives the decision (e.g. "H1"). */
    String signalTimeframe();

    /** Data needed per timeframe. The scanner fetches exactly this, completed bars only. */
    List<TimeframeRequirement> requirements();

    /** Effective parameters, for display and audit. */
    Map<String, Object> parameters();

    StrategyDecision evaluate(StrategyInput input);
}
