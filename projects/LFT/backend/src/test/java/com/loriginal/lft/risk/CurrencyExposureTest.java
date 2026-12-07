package com.loriginal.lft.risk;

import com.loriginal.lft.broker.BrokerPosition;
import com.loriginal.lft.broker.SymbolSpec;
import com.loriginal.lft.risk.CurrencyExposure.Direction;
import com.loriginal.lft.risk.CurrencyExposure.Leg;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static com.loriginal.lft.risk.RiskFixtures.d;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Requirement D: direction-aware exposure on SYNTHETIC specs (EURUSD, USDJPY, XAUUSD, GBPUSD on a USD account). */
class CurrencyExposureTest {

    private static List<Leg> legsOf(String source, boolean buy, String volume, String price, String risk, SymbolSpec s) {
        try {
            return CurrencyExposure.legs(source, buy, d(volume), d(price), d(risk), s);
        } catch (CurrencyExposure.UnvaluableException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void eurusdBuyIsLongEurShortUsd() {
        List<Leg> l = legsOf("new", true, "0.10", "1.10000", "20", RiskFixtures.eurusd().build());
        assertThat(l).hasSize(2);
        // notional = 0.10 x 100000 x 1.10000 x (1.0 / (0.00001 x 100000)) = 11000 USD
        assertThat(l.get(0).currency()).isEqualTo("EUR");
        assertThat(l.get(0).direction()).isEqualTo(Direction.LONG);
        assertThat(l.get(0).notional()).isEqualByComparingTo("11000.00");
        assertThat(l.get(1).currency()).isEqualTo("USD");
        assertThat(l.get(1).direction()).isEqualTo(Direction.SHORT);
    }

    @Test
    void eurusdSellMirrorsTheLegs() {
        List<Leg> l = legsOf("new", false, "0.10", "1.10000", "20", RiskFixtures.eurusd().build());
        assertThat(l.get(0).direction()).isEqualTo(Direction.SHORT);   // EUR
        assertThat(l.get(1).direction()).isEqualTo(Direction.LONG);    // USD
    }

    @Test
    void usdjpyOnAUsdAccountValuesBothLegsViaTheRate() {
        List<Leg> l = legsOf("new", true, "1.00", "150.000", "630", RiskFixtures.usdjpy().build());
        // rate = 0.63 / (0.001 x 100000) = 0.0063; notional = 1 x 100000 x 150 x 0.0063 = 94500 USD
        assertThat(l.get(0).currency()).isEqualTo("USD");
        assertThat(l.get(1).currency()).isEqualTo("JPY");
        assertThat(l.get(0).notional()).isEqualByComparingTo("94500.00");
        assertThat(l.get(0).direction()).isEqualTo(Direction.LONG);
        assertThat(l.get(1).direction()).isEqualTo(Direction.SHORT);
    }

    @Test
    void xauusdBuyIsLongGoldShortUsd() {
        List<Leg> l = legsOf("new", true, "0.10", "2000.00", "50", RiskFixtures.xauusd().build());
        // rate = 1.0 / (0.01 x 100) = 1.0; notional = 0.10 x 100 x 2000 = 20000 USD
        assertThat(l.get(0).currency()).isEqualTo("XAU");
        assertThat(l.get(0).direction()).isEqualTo(Direction.LONG);
        assertThat(l.get(0).notional()).isEqualByComparingTo("20000.00");
        assertThat(l.get(1).currency()).isEqualTo("USD");
    }

    @Test
    void oppositePositionsDoNotNetInTheConcentrationRule() {
        SymbolSpec eur = RiskFixtures.eurusd().build();
        List<Leg> existing = legsOf("existing#1", true, "0.10", "1.10000", "20", eur);
        List<Leg> sell = legsOf("new", false, "0.10", "1.10000", "20", eur);
        // EUR: existing LONG 20; new trade is SHORT EUR: same-direction EUR risk = 0, so 0 + 20 <= limit
        CurrencyExposure.Result r = CurrencyExposure.evaluate(existing, sell, d("50"));
        assertThat(r.passed()).as(r.detail()).isTrue();
        // now same direction: EUR LONG 20 + 20 = 40 <= 50
        List<Leg> buy = legsOf("new", true, "0.10", "1.10000", "20", eur);
        r = CurrencyExposure.evaluate(existing, buy, d("50"));
        assertThat(r.passed()).isTrue();
        r = CurrencyExposure.evaluate(existing, buy, d("39"));
        assertThat(r.passed()).isFalse();   // 40 > 39
        assertThat(r.detail()).contains("opposite-direction risk 0 not netted");
    }

    @Test
    void sharedCurrenciesAccumulateAcrossInstruments() {
        // EURUSD BUY (long EUR) + GBPUSD BUY (long GBP, short USD)
        List<Leg> existing = legsOf("existing#1", true, "0.10", "1.10000", "20", RiskFixtures.eurusd().build());
        List<Leg> gbp = legsOf("new", true, "0.10", "1.30000", "20", RiskFixtures.gbpusd().build());
        CurrencyExposure.Result r = CurrencyExposure.evaluate(existing, gbp, d("100"));
        assertThat(r.passed()).isTrue();
        // USD: EURUSD BUY is SHORT USD 20, GBPUSD BUY is also SHORT USD 20 -> same-direction 40
        Map<String, CurrencyExposure.Totals> t = CurrencyExposure.totals(List.of(existing.get(1), gbp.get(1)));
        assertThat(t.get("USD").shortRisk()).isEqualByComparingTo("40");
        r = CurrencyExposure.evaluate(existing, gbp, d("39"));
        assertThat(r.passed()).isFalse();   // the USD leg 40 > 39
    }

    @Test
    void missingRatesOrContractInfoFailClosed() {
        SymbolSpec noRate = RiskFixtures.eurusd().with(s -> s.tickValue = null).build();
        SymbolSpec noContract = RiskFixtures.eurusd().with(s -> s.contract = null).build();
        for (SymbolSpec bad : List.of(noRate, noContract)) {
            assertThatThrownBy(() -> CurrencyExposure.legs("new", true, d("0.1"), d("1.1"), d("10"), bad))
                    .isInstanceOf(CurrencyExposure.UnvaluableException.class);
        }
        assertThatThrownBy(() -> CurrencyExposure.legs("new", true, d("0.1"), d("1.1"), d("10"), null))
                .isInstanceOf(CurrencyExposure.UnvaluableException.class)
                .hasMessageContaining("no instrument spec");
    }

    @Test
    void riskMustBeKnown() {
        SymbolSpec eur = RiskFixtures.eurusd().build();
        assertThatThrownBy(() -> CurrencyExposure.legs("new", true, d("0.1"), d("1.1"), null, eur))
                .isInstanceOf(CurrencyExposure.UnvaluableException.class)
                .hasMessageContaining("risk to stop unknown");
    }

    @Test
    void existingPositionLegsUseItsOwnSpec() {
        // a USDJPY position valued for the risk engine: open 150.000, SL 149.000, 1 lot -> risk = 1.000/0.001 x 0.63 = 630
        SymbolSpec jpy = RiskFixtures.usdjpy().build();
        BrokerPosition pos = RiskFixtures.position(1, "USDJPY", "BUY", "1.00", "150.000", "149.000", "0", "0");
        BigDecimal risk = RiskMath.positionOpenRisk(pos, jpy);
        assertThat(risk).isEqualByComparingTo("630");
        List<Leg> l = legsOf("p#1", true, "1.00", "150.000", "630", jpy);
        assertThat(l.get(0).currency()).isEqualTo("USD");
        assertThat(l.get(1).currency()).isEqualTo("JPY");
    }
}
