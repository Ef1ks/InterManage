package com.intermanage.backend.sales.dto;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Wydruk porównania sprzedaży. {@code nomenclatures} zawęża wydruk do wybranych pozycji (puste = cały sklep),
 * {@code depth} to poziom, do którego rozwinięte jest wszystko, a {@code expanded} to pozycje rozwinięte ponad niego
 * (kody nomenklatury, {@code brak} = sprzedaż bez nomenklatury), np. to, co jest otwarte na ekranie.
 * {@code previousLabel} to podpis okresu porównania („Rok temu”, „Poprzedni”…). {@code gross} = kwoty sprzedaży
 * i marża % od brutto, inaczej od netto.
 */
public record SalesComparisonPrintRequest(
        @NotNull LocalDate previousFrom,
        @NotNull LocalDate previousTo,
        @NotNull LocalDate currentFrom,
        @NotNull LocalDate currentTo,
        @Size(max = 40) String previousLabel,
        @Size(max = 200) List<String> nomenclatures,
        PeriodSalesDepth depth,
        @Size(max = 3000) List<String> expanded,
        SalesScope scope,
        ComparisonChange change,
        boolean gross) {
}
