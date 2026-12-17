package com.intermanage.backend.sales.dto;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Filtry raportu sprzedaży za okres (parametry zapytania). {@code nomenclatures}: kody rejonów, rodzin albo
 * podrodzin. {@code brands}: marki z kartoteki. {@code suppliers}: kody ostatniego dostawcy artykułu z przyjęć PZ.
 * {@code query}: słowa w nazwie, marce, EAN-ie albo ITM8, wszystkie naraz. {@code parent}: podrodzina rozwijana do
 * artykułów ({@code brak} = bez nomenklatury). {@code depth}: jak głęboko drukować. {@code breakdown}: podział
 * wydruku i Excela na dni, tygodnie, miesiące albo kwartały, {@code weekStart}: pierwszy dzień tygodnia w podziale
 * (domyślnie poniedziałek, sklep liczy też tygodnie czwartek – środa). {@code compareStore}: drugi sklep (swój albo
 * zaprzyjaźniony), którego sprzedaż z tymi samymi filtrami stoi obok naszej. {@code joinStores}: sklepy, których
 * sprzedaż jest zsumowana z naszą (nie razem z {@code compareStore}).
 */
public record PeriodSalesRequest(LocalDate from, LocalDate to, List<String> nomenclatures, List<String> brands,
        List<String> suppliers, String query, String parent, PeriodSalesDepth depth, PeriodSalesBreakdown breakdown,
        DayOfWeek weekStart, UUID compareStore, List<UUID> joinStores) {

    /** Te same filtry bez drugiego sklepu (wydruk, okresy i lista EAN-ów go nie mają). */
    public PeriodSalesRequest withoutCompare() {
        return new PeriodSalesRequest(from, to, nomenclatures, brands, suppliers, query, parent, depth, breakdown,
                weekStart, null, joinStores);
    }

    /** Te same filtry w krótszym okresie (jeden okres podziału). */
    public PeriodSalesRequest withRange(LocalDate rangeFrom, LocalDate rangeTo) {
        return new PeriodSalesRequest(rangeFrom, rangeTo, nomenclatures, brands, suppliers, query, parent, depth,
                breakdown, weekStart, compareStore, joinStores);
    }
}
