package com.loriginal.lft.market.entity;

/**
 * Supported candle timeframes.
 *
 * <p>The {@code label} matches the string stored in the database and exposed
 * through the API. MT5 period constants are referenced in the Python adapter.</p>
 */
public enum Timeframe {

    M1("M1"),
    M5("M5"),
    M15("M15"),
    M30("M30"),
    H1("H1"),
    H4("H4"),
    D1("D1"),
    W1("W1"),
    MN1("MN1");

    private final String label;

    Timeframe(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public static Timeframe fromLabel(String label) {
        for (Timeframe tf : values()) {
            if (tf.label.equalsIgnoreCase(label)) {
                return tf;
            }
        }
        throw new IllegalArgumentException("Unknown timeframe: " + label);
    }
}
