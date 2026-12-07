package com.loriginal.lft.broker;

/** The broker (Python service) answered 404 for the symbol. Still a {@link BrokerStateProvider.BrokerUnavailableException}. */
public class UnknownSymbolException extends BrokerStateProvider.BrokerUnavailableException {
    public UnknownSymbolException(String symbol) {
        super("Unknown symbol at broker: " + symbol);
    }
}
