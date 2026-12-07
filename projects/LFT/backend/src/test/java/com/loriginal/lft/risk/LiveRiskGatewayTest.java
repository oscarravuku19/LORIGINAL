package com.loriginal.lft.risk;

import com.loriginal.lft.broker.BrokerAccount;
import com.loriginal.lft.broker.BrokerDeal;
import com.loriginal.lft.broker.BrokerPosition;
import com.loriginal.lft.broker.BrokerStateProvider;
import com.loriginal.lft.broker.BrokerStateProvider.BrokerUnavailableException;
import com.loriginal.lft.risk.api.KillSwitch;
import com.loriginal.lft.risk.api.RiskContext;
import com.loriginal.lft.risk.api.RiskDecision;
import com.loriginal.lft.risk.api.RiskEngine;
import com.loriginal.lft.risk.api.TradeIntent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static com.loriginal.lft.risk.RiskFixtures.NOW;
import static com.loriginal.lft.risk.RiskFixtures.buy;
import static com.loriginal.lft.risk.RiskFixtures.check;
import static com.loriginal.lft.risk.RiskFixtures.d;
import static com.loriginal.lft.risk.RiskFixtures.failed;
import static com.loriginal.lft.risk.RiskFixtures.position;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LiveRiskGatewayTest {

    private BrokerStateProvider broker;
    private KillSwitch kill;
    private LiveRiskGateway gateway;

    @BeforeEach
    void setUp() {
        broker = mock(BrokerStateProvider.class);
        kill = mock(KillSwitch.class);
        when(kill.state()).thenReturn(new KillSwitch.State(false, null, null, null));
        when(broker.account()).thenReturn(RiskFixtures.account("10000", "10000"));
        when(broker.symbolSpec("EURUSD")).thenReturn(RiskFixtures.eurusd().build());
        when(broker.positions()).thenReturn(List.of());
        when(broker.deals(any(), any())).thenReturn(List.of());
        gateway = gateway(new DefaultRiskEngine(RiskParameters.defaults()));
    }

    private LiveRiskGateway gateway(RiskEngine engine) {
        return new LiveRiskGateway(broker, engine, kill, Clock.fixed(NOW, ZoneOffset.UTC), RiskParameters.defaults());
    }

    private static BrokerDeal deal(long t, String entry, String profit, String commission, String swap, String fee) {
        return new BrokerDeal(t, t, t, "EURUSD", "SELL", entry, d("0.1"), d("1.1"),
                profit == null ? null : d(profit), commission == null ? null : d(commission),
                swap == null ? null : d(swap), fee == null ? null : d(fee), 1_796_800_000L, null, 0L, "c");
    }

    @Test
    void approvesWithLiveStateAndDoesNotTouchOrders() {
        RiskDecision d = gateway.evaluate(buy());
        assertThat(d.approved()).as(d.reasons().toString()).isTrue();
        assertThat(d.volume()).isEqualByComparingTo("0.12");
        verify(broker).account();
        verify(broker).symbolSpec("EURUSD");
    }

    @Test
    void fetchesSpecsForOpenPositionSymbolsToo() {
        when(broker.positions()).thenReturn(List.of(position(1, "GBPUSD", "BUY", "0.15", "1.30000", "1.29800", "0", "0")));
        when(broker.symbolSpec("GBPUSD")).thenReturn(RiskFixtures.gbpusd().build());
        RiskDecision d = gateway.evaluate(buy());
        verify(broker).symbolSpec("GBPUSD");
        assertThat(failed(d)).containsExactly("currency-exposure");   // GBPUSD 30 + EURUSD 24 on USD
    }

    @Test
    void realizedPnlCountsClosingDealsEntryCostsAndCostDeals() {
        when(broker.deals(any(), any())).thenReturn(List.of(
                deal(1, "IN", "0", "-3", "0", "-1"),                 // opening deal: entry commission + fee = -4
                deal(2, "OUT", "10", "-1", "-0.5", "-0.25"),         // 8.25
                deal(3, "INOUT", "-4", null, null, null),            // -4 (null extras = 0)
                deal(4, "OUT_BY", "2", "-0.5", "0", "0"),            // 1.5
                deal(5, null, "100", "0", "0", "0")));               // unknown entry ignored
        ArgumentCaptor<RiskContext> ctx = ArgumentCaptor.forClass(RiskContext.class);
        RiskEngine spy = mock(RiskEngine.class);
        when(spy.evaluate(any(), ctx.capture())).thenAnswer(i -> new DefaultRiskEngine(RiskParameters.defaults())
                .evaluate(i.getArgument(0), i.getArgument(1)));
        gateway(spy).evaluate(buy());

        assertThat(ctx.getValue().realizedPnlToday()).isEqualByComparingTo("1.75");
        assertThat(ctx.getValue().dayStartBalance()).isEqualByComparingTo("9998.25");   // 10000 - 1.75
        assertThat(LiveRiskGateway.realizedPnl(List.of())).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void asksForDealsSinceUtcMidnight() {
        gateway.evaluate(buy());
        ArgumentCaptor<Instant> from = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> to = ArgumentCaptor.forClass(Instant.class);
        verify(broker).deals(from.capture(), to.capture());
        assertThat(from.getValue()).isEqualTo(Instant.parse("2026-12-09T00:00:00Z"));
        assertThat(to.getValue()).isAfterOrEqualTo(NOW);
    }

    @Test
    void realizedLossBlocksThroughTheEngine() {
        when(broker.deals(any(), any())).thenReturn(List.of(deal(1, "OUT", "-95", "0", "0", "0")));
        RiskDecision d = gateway.evaluate(buy());
        assertThat(failed(d)).containsExactly("daily-loss");
    }

    @Test
    void killSwitchStateIsPassedToTheEngine() {
        when(kill.state()).thenReturn(new KillSwitch.State(true, "test", "me", NOW));
        RiskDecision d = gateway.evaluate(buy());
        assertThat(failed(d)).containsExactly("kill-switch");
    }

    @Test
    void peakEquityIsTrackedInMemory() {
        gateway.evaluate(buy());                       // peak 10000
        when(broker.account()).thenReturn(RiskFixtures.account("10000", "9400"));
        RiskDecision d = gateway.evaluate(buy());      // 6 % below the peak (and 6 % floating)
        assertThat(check(d, "peak-drawdown").passed()).isFalse();
        assertThat(check(d, "peak-drawdown").detail()).contains("peak=10000");
    }

    // ---- fail closed -------------------------------------------------------------------------------------

    private void assertFailedClosed(RiskDecision d) {
        assertThat(d.approved()).isFalse();
        assertThat(d.outcome()).isEqualTo(RiskDecision.Outcome.REJECTED);
        assertThat(failed(d)).containsExactly("broker-state");
        assertThat(d.volume()).isNull();
        assertThat(d.symbol()).isEqualTo("EURUSD");
        assertThat(d.side()).isEqualTo(TradeIntent.Side.BUY);
        assertThat(d.parameters()).containsKey("riskPerTradePercent");
        assertThat(d.evaluatedAt()).isEqualTo(NOW);
        assertThat(d.reasons()).hasSize(1);
    }

    @Test
    void failsClosedWhenAccountIsUnavailable() {
        when(broker.account()).thenThrow(new BrokerUnavailableException("down"));
        assertFailedClosed(gateway.evaluate(buy()));
    }

    @Test
    void failsClosedWhenSpecIsUnavailable() {
        when(broker.symbolSpec("EURUSD")).thenThrow(new BrokerUnavailableException("404"));
        assertFailedClosed(gateway.evaluate(buy()));
    }

    @Test
    void failsClosedWhenPositionsAreUnavailable() {
        when(broker.positions()).thenThrow(new BrokerUnavailableException("down"));
        assertFailedClosed(gateway.evaluate(buy()));
    }

    @Test
    void failsClosedWhenDealsAreUnavailable() {
        when(broker.deals(any(), any())).thenThrow(new BrokerUnavailableException("down"));
        assertFailedClosed(gateway.evaluate(buy()));
    }

    @Test
    void failsClosedOnUnexpectedRuntimeErrors() {
        when(broker.positions()).thenThrow(new IllegalStateException("boom"));
        assertFailedClosed(gateway.evaluate(buy()));
    }

    @Test
    void failsClosedWhenKillSwitchCannotBeRead() {
        when(kill.state()).thenThrow(new IllegalStateException("db down"));
        assertFailedClosed(gateway.evaluate(buy()));
    }

    @Test
    void failsClosedWhenADealHasNoProfit() {
        when(broker.deals(any(), any())).thenReturn(List.of(deal(1, "OUT", null, "0", "0", "0")));
        assertFailedClosed(gateway.evaluate(buy()));
    }

    @Test
    void failsClosedWhenBalanceIsMissing() {
        BrokerAccount a = RiskFixtures.account("10000", "10000");
        when(broker.account()).thenReturn(new BrokerAccount(a.login(), a.server(), a.company(), a.currency(), null,
                a.equity(), a.margin(), a.marginFree(), a.marginLevel(), a.leverage(), "DEMO", true, true));
        assertFailedClosed(gateway.evaluate(buy()));
    }

    @Test
    void failsClosedWhenTheEngineThrows() {
        RiskEngine broken = mock(RiskEngine.class);
        when(broken.evaluate(any(), any())).thenThrow(new IllegalStateException("bug"));
        assertFailedClosed(gateway(broken).evaluate(buy()));
        verify(broker, never()).symbolSpec(eq("USDJPY"));
    }
}
