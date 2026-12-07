package com.loriginal.lft.broker;

import java.time.Instant;
import java.util.List;

/**
 * Read-only broker state (account, instrument specs, positions, deals). Implemented against the Python
 * MT5 service. Never places or modifies orders.
 *
 * <p>All methods throw {@link BrokerUnavailableException} when the state cannot be obtained; callers must
 * treat that as "unknown" and fail closed (e.g. the risk gateway rejects).</p>
 */
public interface BrokerStateProvider {

    BrokerAccount account();

    SymbolSpec symbolSpec(String symbol);

    List<BrokerPosition> positions();

    /** Deals with UTC time in [fromUtc, toUtc). */
    List<BrokerDeal> deals(Instant fromUtc, Instant toUtc);

    class BrokerUnavailableException extends RuntimeException {
        public BrokerUnavailableException(String message) {
            super(message);
        }

        public BrokerUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
