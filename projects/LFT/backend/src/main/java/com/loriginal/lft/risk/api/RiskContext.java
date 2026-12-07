package com.loriginal.lft.risk.api;

import com.loriginal.lft.broker.BrokerAccount;
import com.loriginal.lft.broker.BrokerPosition;
import com.loriginal.lft.broker.SymbolSpec;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Everything the pure risk engine may look at (shared contract). Built by the live gateway from the broker,
 * or by the backtester from its simulated account.
 *
 * @param specs                 instrument specs by symbol; must include the intent symbol and every open-position symbol
 * @param realizedPnlToday      realized P/L (incl. commission, swap) since the start of the current UTC trading day, account currency
 * @param dayStartBalance       balance at the start of the current UTC trading day, account currency
 * @param peakEquity            highest equity observed (for drawdown); null when unknown
 * @param killSwitchEngaged     central kill switch state; engaged means reject everything
 * @param now                   evaluation time (UTC)
 */
public record RiskContext(
        BrokerAccount account,
        Map<String, SymbolSpec> specs,
        List<BrokerPosition> openPositions,
        BigDecimal realizedPnlToday,
        BigDecimal dayStartBalance,
        BigDecimal peakEquity,
        boolean killSwitchEngaged,
        Instant now
) {
    public RiskContext {
        specs = Map.copyOf(specs);
        openPositions = List.copyOf(openPositions);
    }
}
