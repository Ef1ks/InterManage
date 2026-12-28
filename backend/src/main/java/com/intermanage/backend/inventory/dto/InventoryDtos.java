package com.intermanage.backend.inventory.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.collector.dto.CollectorFileDtos;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Inwentura prowadzona w Mercalys (Magazyn i dane → Inwentaryzacja). */
public final class InventoryDtos {

    private InventoryDtos() {
    }

    /** {@code closedAt} puste: trwa. */
    public record Inventory(UUID id, int number, String name, Instant startedAt, Instant closedAt, String closedBy,
            Instant createdAt, String createdBy) {
    }

    /** Trwająca inwentura sklepu; {@code inventory} puste, gdy żadnej nie ma. */
    public record Current(Inventory inventory) {
    }

    public record SaveRequest(
            @NotNull(message = "Wpisz numer inwentury z Mercalys")
            @Min(value = 1, message = "Numer inwentury to liczba od 1")
            @Max(value = 99_999_999, message = "Numer inwentury ma najwyżej 8 cyfr") Integer number,
            @Size(max = 100, message = "Nazwa ma najwyżej 100 znaków") String name,
            @NotNull(message = "Wybierz początek liczenia") Instant startedAt) {
    }

    /**
     * {@code files}: pliki wgrane od początku liczenia (od najnowszego), a przy trwającej inwenturze najpierw te, które
     * jeszcze czekają.
     */
    public record Details(Inventory inventory, List<CollectorFileDtos.Response> files) {
    }

    /** Artykuły ze wszystkich wgranych plików; {@code total}: ile ich jest razem (strona pokazuje część). */
    public record Articles(List<Article> items, long total) {
    }

    /** Ilość razem i z każdego pliku osobno ({@code parts}). */
    public record Article(String ean, String itm8, String name, BigDecimal quantity, List<Part> parts) {
    }

    public record Part(UUID fileId, BigDecimal quantity) {
    }
}
