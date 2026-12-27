package com.intermanage.backend.sales.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import com.intermanage.backend.market.dto.HourlySalesReport;

/**
 * „Dzisiaj” na pulpicie, bez marży. {@code expected}: sklep pobiera sprzedaż w trakcie dnia (inaczej panelu nie ma).
 * {@code tills} puste = kasy jeszcze nie pobrane; {@code departments} puste = Mercalys jeszcze nie pobrany.
 */
public record TodayPanel(LocalDate day, LocalDate previousDay, boolean expected, Tills tills,
        LocalDateTime departmentsAt, List<Department> departments) {

    /**
     * {@code comparable} i {@code previousComparable}: te same pełne godziny obu dni, do {@code until}; puste, gdy nie ma
     * czego porównać.
     */
    public record Tills(Instant importedAt, HourlySalesReport.Totals total, int until,
            HourlySalesReport.Totals comparable, HourlySalesReport.Totals previousComparable) {
    }

    public record Department(String code, String name, BigDecimal gross, BigDecimal share, BigDecimal previousShare) {
    }
}
