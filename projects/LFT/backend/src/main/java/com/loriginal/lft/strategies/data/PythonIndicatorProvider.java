package com.loriginal.lft.strategies.data;

import com.loriginal.lft.analytics.dto.PythonAnalysisRequest;
import com.loriginal.lft.analytics.dto.PythonAnalysisResponse;
import com.loriginal.lft.analytics.dto.PythonIndicatorPoint;
import com.loriginal.lft.analytics.dto.PythonOhlcvBar;
import com.loriginal.lft.analytics.service.AnalyticsClient;
import com.loriginal.lft.strategies.engine.Bar;
import com.loriginal.lft.strategies.engine.IndicatorSpec;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Indicators from the existing Python analysis engine ({@code POST /analysis/compute}) through the
 * existing {@link AnalyticsClient}. Stateless: nothing is persisted (unlike {@code AnalysisService}).
 * The EMA/RSI/ATR formulas are therefore the ones already used by LFT analytics (EMA seeded with an SMA,
 * Wilder RSI and ATR).
 */
@Service
public class PythonIndicatorProvider implements IndicatorProvider {

    /** Python computes ADX and swings on every call; these values are not used by the strategy. */
    private static final int UNUSED_ADX_PERIOD = 14;
    private static final int UNUSED_SWING_LOOKBACK = 5;
    private static final int DEFAULT_PERIOD = 14;

    private final AnalyticsClient client;

    public PythonIndicatorProvider(AnalyticsClient client) {
        this.client = client;
    }

    @Override
    public Map<String, List<BigDecimal>> compute(String symbol, String timeframe, List<Bar> bars, IndicatorSpec spec) {
        List<PythonOhlcvBar> payload = bars.stream()
                .map(b -> new PythonOhlcvBar(b.openTimeUtc(), b.open(), b.high(), b.low(), b.close(), b.tickVolume()))
                .toList();
        PythonAnalysisRequest req = new PythonAnalysisRequest(symbol, timeframe, payload, spec.emaPeriods(),
                spec.rsiPeriod() != null ? spec.rsiPeriod() : DEFAULT_PERIOD,
                spec.atrPeriod() != null ? spec.atrPeriod() : DEFAULT_PERIOD,
                UNUSED_ADX_PERIOD, UNUSED_SWING_LOOKBACK);

        PythonAnalysisResponse resp;
        try {
            resp = client.computeAnalysis(req).orElseThrow(() ->
                    new IndicatorUnavailableException("Python analysis service unreachable"));
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new IndicatorUnavailableException("Python analysis service error: " + e.getMessage(), e);
        }
        return align(bars, spec, resp);
    }

    /** Map Python's sparse indicator points onto the bar index; reject anything that does not line up. */
    static Map<String, List<BigDecimal>> align(List<Bar> bars, IndicatorSpec spec, PythonAnalysisResponse resp) {
        if (resp.barsAnalysed() != bars.size()) {
            throw new IndicatorUnavailableException("Python analysed " + resp.barsAnalysed() + " bars, expected " + bars.size());
        }
        Map<Instant, Integer> index = new HashMap<>();
        for (int i = 0; i < bars.size(); i++) index.put(bars.get(i).openTimeUtc(), i);

        Map<String, List<BigDecimal>> out = new HashMap<>();
        for (String key : spec.keys()) out.put(key, new ArrayList<>(Collections.nCopies(bars.size(), null)));

        List<PythonIndicatorPoint> points = resp.indicators() != null ? resp.indicators() : List.of();
        for (PythonIndicatorPoint pt : points) {
            String key = pt.indicator() + "_" + pt.period();
            List<BigDecimal> series = out.get(key);
            if (series == null) continue; // ADX, DI and unrequested periods
            Integer i = index.get(pt.openTime());
            if (i == null) {
                throw new IndicatorUnavailableException("Python returned " + key + " for unknown bar time " + pt.openTime());
            }
            series.set(i, pt.value());
        }
        return out;
    }
}
