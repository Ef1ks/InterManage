package com.intermanage.backend.sales.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.NavigableMap;
import java.util.SortedMap;

/**
 * Sprzedaż artykułu w dniach, w których był na stanie. Historii stanów nie mamy, więc okresy dostępności odtwarzamy z
 * dostaw: po każdej dostawie towar był od dnia przyjęcia do ostatniej sprzedaży przed kolejną dostawą (albo przed
 * końcem danych). Dostawa, po której nic się nie sprzedało, nie daje okresu, bo nie wiadomo, ile towar leżał. Średnia z
 * całego czasu zaniżałaby sprzedaż artykułu, którego długo nie było.
 */
public final class InStockSales {

    private static final BigDecimal DAYS_IN_WEEK = BigDecimal.valueOf(7);

    private InStockSales() {
    }

    /** {@code days}: dni na stanie, {@code sold}: sprzedana w nich ilość. */
    public record Result(int days, BigDecimal sold) {

        /** Sprzedaż tygodniowa w dniach na stanie. */
        public BigDecimal weekly() {
            return sold.multiply(DAYS_IN_WEEK).divide(BigDecimal.valueOf(days), 2, RoundingMode.HALF_UP);
        }
    }

    /** Sprzedaż po dostawie z dnia {@code start}: {@code days} dni do ostatniej sprzedaży przed kolejną dostawą. */
    public record Period(LocalDate start, int days, BigDecimal sold, boolean outsideBase) {
    }

    /** Okresy po dostawach i sprzedaż sprzed pierwszej znanej dostawy ({@code before}, null = nie było), {@code sales}: dzienna. */
    public record History(Result before, List<Period> periods, NavigableMap<LocalDate, BigDecimal> sales) {

        /** Okresy na stanie razem albo null, gdy po żadnej dostawie nic się nie sprzedało. */
        public Result total() {
            return periods.isEmpty() ? null
                    : new Result(periods.stream().mapToInt(Period::days).sum(),
                            periods.stream().map(Period::sold).reduce(BigDecimal.ZERO, BigDecimal::add));
        }
    }

    /**
     * @param deliveries dni z dostawą; wartość: czy któraś dostawa dnia była spoza bazy
     * @param sales      sprzedaż dzienna (tylko dni z ilością > 0)
     * @param lastDay    ostatni dzień z wgraną sprzedażą
     */
    public static History history(NavigableMap<LocalDate, Boolean> deliveries,
            NavigableMap<LocalDate, BigDecimal> sales, LocalDate lastDay) {
        List<Period> periods = new ArrayList<>();
        deliveries.forEach((start, outsideBase) -> {
            LocalDate next = deliveries.higherKey(start);
            LocalDate end = next != null ? next : lastDay.plusDays(1);
            if (!start.isBefore(end)) {
                return;
            }
            SortedMap<LocalDate, BigDecimal> window = sales.subMap(start, end);
            if (!window.isEmpty()) {
                periods.add(new Period(start, days(start, window.lastKey()), sum(window), outsideBase));
            }
        });
        SortedMap<LocalDate, BigDecimal> earlier = deliveries.isEmpty() ? sales : sales.headMap(deliveries.firstKey());
        Result before = earlier.isEmpty() ? null
                : new Result(days(earlier.firstKey(), earlier.lastKey()), sum(earlier));
        return new History(before, periods, sales);
    }

    private static int days(LocalDate from, LocalDate to) {
        return (int) ChronoUnit.DAYS.between(from, to) + 1;
    }

    private static BigDecimal sum(SortedMap<LocalDate, BigDecimal> sales) {
        return sales.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
