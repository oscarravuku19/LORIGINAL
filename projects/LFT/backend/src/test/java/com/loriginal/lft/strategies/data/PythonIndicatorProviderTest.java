package com.loriginal.lft.strategies.data;

import com.loriginal.lft.analytics.dto.PythonAnalysisResponse;
import com.loriginal.lft.analytics.dto.PythonIndicatorPoint;
import com.loriginal.lft.analytics.service.AnalyticsClient;
import com.loriginal.lft.strategies.StrategyFixtures;
import com.loriginal.lft.strategies.data.IndicatorProvider.IndicatorUnavailableException;
import com.loriginal.lft.strategies.engine.Bar;
import com.loriginal.lft.strategies.engine.IndicatorSpec;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Mapping of the existing Python /analysis/compute response onto bar indices. */
class PythonIndicatorProviderTest {

    private static final Instant T0 = Instant.parse("2026-12-07T06:00:00Z");
    private static final List<Bar> BARS = List.of(
            StrategyFixtures.bar(T0, 3600, "1.1", "1.2", "1.0", "1.1"),
            StrategyFixtures.bar(T0.plusSeconds(3600), 3600, "1.1", "1.2", "1.0", "1.1"),
            StrategyFixtures.bar(T0.plusSeconds(7200), 3600, "1.1", "1.2", "1.0", "1.1"));
    private static final IndicatorSpec SPEC = new IndicatorSpec(List.of(2), 2, 2);

    private static PythonAnalysisResponse resp(int analysed, PythonIndicatorPoint... pts) {
        return new PythonAnalysisResponse("EURUSD", "H1", analysed, List.of(pts), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }

    private static PythonIndicatorPoint pt(Instant t, String ind, int period, String v) {
        return new PythonIndicatorPoint(t, ind, period, new BigDecimal(v));
    }

    @Test
    void sparsePointsAreAlignedAndUnrequestedOnesIgnored() {
        Map<String, List<BigDecimal>> m = PythonIndicatorProvider.align(BARS, SPEC, resp(3,
                pt(T0.plusSeconds(3600), "EMA", 2, "1.15"), pt(T0.plusSeconds(7200), "EMA", 2, "1.16"),
                pt(T0.plusSeconds(7200), "RSI", 2, "61.5"), pt(T0.plusSeconds(7200), "ATR", 2, "0.2"),
                pt(T0.plusSeconds(7200), "ADX", 14, "30"), pt(T0.plusSeconds(7200), "EMA", 50, "1.0")));

        assertThat(m).containsOnlyKeys("EMA_2", "RSI_2", "ATR_2");
        assertThat(m.get("EMA_2")).containsExactly(null, new BigDecimal("1.15"), new BigDecimal("1.16"));
        assertThat(m.get("RSI_2")).containsExactly(null, null, new BigDecimal("61.5"));
    }

    @Test
    void inconsistentResponsesAreRejected() {
        assertThatThrownBy(() -> PythonIndicatorProvider.align(BARS, SPEC, resp(2)))
                .isInstanceOf(IndicatorUnavailableException.class).hasMessageContaining("analysed 2");
        assertThatThrownBy(() -> PythonIndicatorProvider.align(BARS, SPEC, resp(3, pt(T0.minusSeconds(60), "EMA", 2, "1"))))
                .isInstanceOf(IndicatorUnavailableException.class).hasMessageContaining("unknown bar time");
    }

    @Test
    void unreachableOrFailingServiceIsUnavailable() {
        AnalyticsClient c = mock(AnalyticsClient.class);
        when(c.computeAnalysis(any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> new PythonIndicatorProvider(c).compute("EURUSD", "H1", BARS, SPEC))
                .isInstanceOf(IndicatorUnavailableException.class).hasMessageContaining("unreachable");

        when(c.computeAnalysis(any())).thenThrow(new IllegalStateException("HTTP 500"));
        assertThatThrownBy(() -> new PythonIndicatorProvider(c).compute("EURUSD", "H1", BARS, SPEC))
                .isInstanceOf(IndicatorUnavailableException.class).hasMessageContaining("HTTP 500");
    }
}
