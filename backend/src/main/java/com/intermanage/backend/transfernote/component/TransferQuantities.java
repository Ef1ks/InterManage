package com.intermanage.backend.transfernote.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

/**
 * Ilości do porównania, z dokładnością Mercalys. Na MM z aplikacji waga bywa co do grama (2,837 kg), a dokument ma dwa
 * miejsca (2,84 kg): to ta sama ilość, a nie różnica do poprawienia.
 */
public final class TransferQuantities {

    private static final int MERCALYS_SCALE = 2;

    private TransferQuantities() {
    }

    /** Ilość, jaką zapisze Mercalys; bez zer na końcu, więc nadaje się do {@code equals}. */
    public static BigDecimal rounded(BigDecimal quantity) {
        return quantity.setScale(MERCALYS_SCALE, RoundingMode.HALF_UP).stripTrailingZeros();
    }

    public static BigDecimal difference(BigDecimal received, BigDecimal issued) {
        return rounded(received).subtract(rounded(issued)).stripTrailingZeros();
    }

    public static boolean same(BigDecimal received, BigDecimal issued) {
        return difference(received, issued).signum() == 0;
    }

    /** Zaokrągla sumy w mapie i usuwa z niej zera. */
    static Map<String, BigDecimal> plain(Map<String, BigDecimal> values) {
        values.replaceAll((key, value) -> rounded(value));
        values.values().removeIf(value -> value.signum() == 0);
        return values;
    }
}
