package com.intermanage.backend.sales.dto;

import java.time.LocalDate;

/** Jeden okres podziału sprzedaży za okres z sumami (te same filtry co raport). */
public record PeriodSalesSlice(String label, LocalDate from, LocalDate to, int articleCount,
        PeriodSalesReport.Figures figures) {
}
