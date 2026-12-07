package com.loriginal.lft.market.time;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Provides the broker time rule used by ingestion, backfill and API time filters (S4).
 *
 * <p>The Python service connects to one MT5 terminal (MetaQuotes-Demo), so a single rule applies.
 * A different broker server requires a new, separately verified rule id; it must never be
 * configured by editing the zone of an existing rule.</p>
 */
@Configuration
public class BrokerTimeConfig {

    private static final Logger log = LoggerFactory.getLogger(BrokerTimeConfig.class);

    /** UTC clock for "now" in market-data code; replaceable in tests. */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public BrokerTimeConverter brokerTimeConverter() {
        BrokerTimeConverter c = BrokerTimeConverter.metaQuotesDemo();
        log.info("Broker time rule {} (zone {}, tzdb {})", c.ruleId(), c.zone(), c.tzdbVersion());
        return c;
    }
}
