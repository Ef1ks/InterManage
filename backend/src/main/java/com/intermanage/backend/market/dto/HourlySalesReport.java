package com.intermanage.backend.market.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Sprzedaż w podziale na godziny i dzień porównania. {@code complete}: dzień pobrany po zamknięciu; w trwającym dniu
 * {@code comparableUntil} to pierwsza godzina, której jeszcze nie ma w całości (24 = cały dzień), a sumy
 * {@code comparable} i {@code previousComparable} obejmują w obu dniach te same, pełne godziny. {@code importedAt} puste
 * = raportu za dzień jeszcze nie ma.
 */
public record HourlySalesReport(LocalDate day, LocalDate previousDay, Instant importedAt, boolean complete,
        boolean previousAvailable, int comparableUntil, List<Row> hours, Totals total, Totals comparable,
        Totals previousComparable) {

    /** {@code hour} 13 = od 13:00 do 14:00; puste wartości = w tej godzinie nie było sprzedaży. */
    public record Row(int hour, Integer customers, BigDecimal gross, BigDecimal basket, Integer previousCustomers,
            BigDecimal previousGross, BigDecimal previousBasket) {
    }

    public record Totals(int customers, BigDecimal gross, BigDecimal basket) {
    }
}
