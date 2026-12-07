package com.loriginal.lft.strategies.scan;

import com.loriginal.lft.strategies.engine.StrategyDecision;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Result of scanning several instruments with one strategy. Held in memory only (latest per strategy);
 * nothing is written to the database.
 *
 * @param statusCounts   number of results per {@link StrategyDecision.Status}
 * @param candidates     the CANDIDATE results only (analysis, not orders)
 * @param results        one decision per requested symbol, in request order
 */
public record ScanReport(
        String strategyId,
        String strategyVersion,
        Instant startedAt,
        Instant completedAt,
        List<String> symbols,
        Map<String, Long> statusCounts,
        List<StrategyDecision> candidates,
        List<StrategyDecision> results
) {
    public ScanReport {
        symbols = List.copyOf(symbols);
        statusCounts = Map.copyOf(statusCounts);
        candidates = List.copyOf(candidates);
        results = List.copyOf(results);
    }
}
