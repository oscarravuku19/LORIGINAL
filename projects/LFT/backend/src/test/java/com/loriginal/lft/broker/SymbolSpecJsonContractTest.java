package com.loriginal.lft.broker;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class SymbolSpecJsonContractTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void readsPythonSpecWithHumanReadableAndNumericFillingModes() throws Exception {
        String json = """
                {
                  "symbol": "EURUSD",
                  "digits": 5,
                  "point": "0.00001",
                  "trade_tick_size": "0.00001",
                  "trade_tick_value": "1.0",
                  "trade_tick_value_profit": "1.0",
                  "trade_tick_value_loss": "1.0",
                  "trade_contract_size": "100000.0",
                  "volume_min": "0.01",
                  "volume_max": "100.0",
                  "volume_step": "0.01",
                  "currency_base": "EUR",
                  "currency_profit": "USD",
                  "currency_margin": "EUR",
                  "stops_level": 10,
                  "freeze_level": 0,
                  "spread_points": 12,
                  "trade_mode": "FULL",
                  "filling_mode": "FOK",
                  "filling_mode_flags": 1,
                  "bid": "1.10000",
                  "ask": "1.10012",
                  "tick_time_msc": 1800000000123
                }
                """;

        SymbolSpec spec = mapper.readValue(json, SymbolSpec.class);

        assertThat(spec.symbol()).isEqualTo("EURUSD");
        assertThat(spec.tradeTickValueLoss()).isEqualByComparingTo("1.0");
        assertThat(spec.tradeMode()).isEqualTo("FULL");
        assertThat(spec.fillingMode()).isEqualTo(1);
        assertThat(spec.bid()).isEqualByComparingTo("1.10000");
        assertThat(spec.ask()).isEqualByComparingTo("1.10012");
    }
}
