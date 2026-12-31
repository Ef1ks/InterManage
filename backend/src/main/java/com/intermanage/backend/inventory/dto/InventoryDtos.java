package com.intermanage.backend.inventory.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.collector.dto.CollectorFileDtos;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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
     * Ile artykułów ze stanem innym niż 0 policzono, bez działów produkcji (24, 36, 46); {@code groups}: rejony, w nich
     * rodziny i podrodziny.
     */
    public record Progress(ProgressPart all, ProgressQuantity quantity, List<ProgressGroup> groups) {
    }

    /** Suma policzonych ilości i suma stanów (na plusie minus na minusie); policzone może być większe od stanu. */
    public record ProgressQuantity(BigDecimal counted, BigDecimal stock) {
    }

    public record ProgressPart(int counted, int total) {
    }

    /**
     * {@code code} puste: artykuły bez nomenklatury. {@code production}: mięso, drób i garmaż, które nie wchodzą do
     * wyniku całego sklepu.
     */
    public record ProgressGroup(String code, String name, ProgressPart part, boolean production,
            List<ProgressGroup> groups) {
    }

    /** Marki i ostatni dostawcy artykułów tej inwentury; {@code value} „-”: bez marki albo bez dostawcy. */
    public record FilterOptions(List<Option> brands, List<Option> suppliers) {
    }

    public record Option(String value, String label, int count) {
    }

    /**
     * Ręczna zmiana policzonej ilości. {@code previous}: ilość, którą widziała osoba (puste: nie policzono); gdy w tym
     * czasie doszła lista, zmiana jest odrzucana.
     */
    public record CorrectionRequest(
            @NotBlank(message = "Nie wiadomo, którego artykułu dotyczy zmiana") String code,
            BigDecimal previous,
            @NotNull(message = "Wpisz ilość")
            @PositiveOrZero(message = "Ilość nie może być ujemna")
            @Digits(integer = 9, fraction = 3, message = "Ilość ma najwyżej 3 miejsca po przecinku")
            BigDecimal quantity) {
    }

    /** {@code before} puste: artykuł nie był policzony. */
    public record Correction(UUID id, BigDecimal before, BigDecimal after, BigDecimal change, Instant createdAt,
            String createdBy) {
    }

    /**
     * {@code code} wskazuje artykuł przy zmianie ilości; {@code corrections}: ręczne zmiany, od najstarszej.
     * {@code counted} puste: nie ma go na żadnej liście, wtedy różnica liczy się od zera. {@code parts}: ile policzono
     * w każdym pliku. {@code differenceValue} puste, gdy kartoteka nie ma ceny zakupu.
     */
    public record Article(String code, String ean, String itm8, String name, String nomenclature, BigDecimal counted,
            BigDecimal stock, BigDecimal difference, BigDecimal differenceValue, List<Part> parts,
            List<Correction> corrections) {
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
     * {@code brands} i {@code suppliers} (kod ostatniego dostawcy) jak w {@link FilterOptions}; puste wartości są
     * pomijane, bo strona dokłada jedną, żeby przecinek w nazwie marki nie dzielił jej na dwie.
     */
    public record Filter(String search, Scope scope, Difference difference, @PositiveOrZero BigDecimal minimum,
            Measure measure, List<String> nomenclatures, List<String> brands, List<String> suppliers, Order sort) {

        public Filter {
            search = search == null ? "" : search.strip();
            scope = scope == null ? Scope.COUNTED : scope;
            difference = difference == null ? Difference.ANY : difference;
            measure = measure == null ? Measure.VALUE : measure;
            nomenclatures = nomenclatures == null ? List.of() : nomenclatures;
            brands = filled(brands);
            suppliers = filled(suppliers);
            sort = sort == null ? Order.VALUE : sort;
        }

        private static List<String> filled(List<String> values) {
            return values == null ? List.of() : values.stream().filter(value -> !value.isBlank()).toList();
        }
    }
}
