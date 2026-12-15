package com.intermanage.backend.sales.component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.NavigableMap;

import com.intermanage.backend.sales.component.InStockSales.Period;

/**
 * O ile rodzina sprzedawała się po dostawie lepiej niż zwykle (np. przed świętami). Przez to dzielimy rotację artykułu,
 * żeby wzrost całej sprzedaży nie wyglądał na nagłą rotację jednego towaru. Spadku nie skalujemy.
 *
 * @param family  sprzedaż dzienna rodziny z ostatniego roku
 * @param article sprzedaż dzienna artykułu, odejmowana od rodziny
 * @param lastDay ostatni dzień z wgraną sprzedażą
 */
public record FamilyGrowth(NavigableMap<LocalDate, BigDecimal> family, NavigableMap<LocalDate, BigDecimal> article,
        LocalDate lastDay) {

    /** Porównujemy co najmniej cały tydzień, bo sobota sprzedaje się inaczej niż poniedziałek. */
    private static final int MIN_DAYS = 7;
    /** Więcej to już nie sezon, tylko kilka okazji naraz w małej rodzinie. */
    private static final double MAX_GROWTH = 3;

    /** Od 1 (zwykła sprzedaż albo niższa) do 3. */
    public double of(Period period) {
        if (family == null || family.isEmpty()) {
            return 1;
        }
        LocalDate to = period.start().plusDays(Math.max(period.days(), MIN_DAYS) - 1);
        if (to.isAfter(lastDay)) {
            to = lastDay;
        }
        LocalDate weekEarlier = to.minusDays(MIN_DAYS - 1);
        LocalDate from = period.start().isBefore(weekEarlier) ? period.start() : weekEarlier;
        double usual = daily(family.firstKey(), lastDay);
        return usual <= 0 ? 1 : Math.clamp(daily(from, to) / usual, 1, MAX_GROWTH);
    }

    private double daily(LocalDate from, LocalDate to) {
        return (sum(family, from, to) - sum(article, from, to)) / (ChronoUnit.DAYS.between(from, to) + 1);
    }

    private static double sum(NavigableMap<LocalDate, BigDecimal> sales, LocalDate from, LocalDate to) {
        return sales.subMap(from, true, to, true).values().stream().mapToDouble(BigDecimal::doubleValue).sum();
    }
}
