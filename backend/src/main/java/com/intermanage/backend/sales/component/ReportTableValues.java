package com.intermanage.backend.sales.component;

import java.math.BigDecimal;

/** Liczba z komórki tabeli raportu wysłanej z przeglądarki (zapis z kropką); {@code null}, gdy to nie liczba. */
public final class ReportTableValues {

    private ReportTableValues() {
    }

    public static BigDecimal number(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
