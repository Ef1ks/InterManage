package com.intermanage.backend.inventory.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.collector.dto.CollectorFileDtos;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** Inwentura prowadzona w Mercalys (Magazyn i dane → Inwentaryzacja). */
public final class InventoryDtos {

    private InventoryDtos() {
    }

    /**
     * {@code closedAt} puste: trwa. {@code stockDate}: dzień zatrzymania stanów, {@code stockFrozenAt}: czas raportu
     * kartoteki, z którego są zatrzymane stany (puste, dopóki nie są zatrzymane).
     */
    public record Inventory(UUID id, int number, String name, Instant startedAt, LocalDate stockDate,
            LocalDateTime stockFrozenAt, Instant closedAt, String closedBy, Instant createdAt, String createdBy) {
    }

    /** Trwająca inwentura sklepu; {@code inventory} puste, gdy żadnej nie ma. */
    public record Current(Inventory inventory) {
    }

    public record SaveRequest(
            @NotNull(message = "Wpisz numer inwentury z Mercalys")
            @Min(value = 1, message = "Numer inwentury to liczba od 1")
            @Max(value = 99_999_999, message = "Numer inwentury ma najwyżej 8 cyfr") Integer number,
            @Size(max = 100, message = "Nazwa ma najwyżej 100 znaków") String name,
            @NotNull(message = "Wybierz początek liczenia") Instant startedAt,
            /** Puste: dzień początku liczenia. */
            LocalDate stockDate) {
    }

    /**
     * {@code files}: pliki wgrane od początku liczenia (od najnowszego), a przy trwającej inwenturze najpierw te, które
     * jeszcze czekają. {@code stockReportAt}: raport, z którego są pokazywane stany, zatrzymane albo ostatnie; puste,
     * gdy sklep nie ma jeszcze kartoteki.
     */
    public record Details(Inventory inventory, LocalDateTime stockReportAt, List<CollectorFileDtos.Response> files) {
    }

    /** Porównanie ze stanem; {@code total} i {@code summary} liczą wszystkie pasujące, strona pokazuje część. */
    public record Articles(List<Article> items, long total, Summary summary) {
    }

    /** Kwoty w cenach zakupu netto: brak jest ujemny, nadwyżka dodatnia. */
    public record Summary(int shortCount, BigDecimal shortValue, int overCount, BigDecimal overValue,
            BigDecimal netValue) {
    }

    /**
     * {@code counted} puste: nie ma go na żadnej liście, wtedy różnica liczy się od zera. {@code parts}: ile policzono
     * w każdym pliku. {@code differenceValue} puste, gdy kartoteka nie ma ceny zakupu.
     */
    public record Article(String ean, String itm8, String name, String nomenclature, BigDecimal counted,
            BigDecimal stock, BigDecimal difference, BigDecimal differenceValue, List<Part> parts) {
    }

    public record Part(UUID fileId, BigDecimal quantity) {
    }

    /** Rejon z rodzinami; {@code code} puste: artykuły bez nomenklatury. */
    public record NomenclatureResult(String code, String name, int counted, int uncounted, BigDecimal uncountedValue,
            BigDecimal shortValue, BigDecimal overValue, BigDecimal netValue, List<NomenclatureResult> families) {
    }

    public enum Scope {
        COUNTED, UNCOUNTED, ALL
    }

    public enum Difference {
        ANY, DIFFERENT, SHORT, OVER, EQUAL
    }

    public enum Measure {
        VALUE, QUANTITY
    }

    public enum Order {
        VALUE, QUANTITY, NAME
    }

    /**
     * Filtry porównania; puste pole = bez ograniczenia. {@code minimum}: różnica co najmniej taka, na plus albo na
     * minus, w złotych zakupu albo w ilości ({@code measure}). {@code nomenclatures}: początki kodu podrodziny.
     */
    public record Filter(String search, Scope scope, Difference difference, @PositiveOrZero BigDecimal minimum,
            Measure measure, List<String> nomenclatures, Order sort) {

        public Filter {
            search = search == null ? "" : search.strip();
            scope = scope == null ? Scope.COUNTED : scope;
            difference = difference == null ? Difference.ANY : difference;
            measure = measure == null ? Measure.VALUE : measure;
            nomenclatures = nomenclatures == null ? List.of() : nomenclatures;
            sort = sort == null ? Order.VALUE : sort;
        }
    }
}
