package com.loriginal.lft.market.tick;

/** The tick could not be obtained from the Python service. */
public class TickUnavailableException extends RuntimeException {
    public TickUnavailableException(String message) {
        super(message);
    }

    public TickUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
