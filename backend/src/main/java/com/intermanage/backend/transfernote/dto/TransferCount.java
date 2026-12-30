package com.intermanage.backend.transfernote.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Liczenie towaru z MM przez magazyniera. */
public final class TransferCount {

    private static final String QUANTITY = "Ilość: najwyżej 5 cyfr i 3 miejsca po przecinku";

    private TransferCount() {
    }

    /** MM na liście do przeliczenia. {@code recount}: ponowne przeliczenie, {@code reason} mówi dlaczego. */
    public record Task(UUID noteId, UUID documentId, String number, LocalDate date, String fromStore, int lineCount,
            boolean recount, String reason) {
    }

    /** Artykuły do policzenia. */
    public record Sheet(Task task, List<Item> items) {
    }

    /**
     * {@code codes}: wszystkie kody towaru w sklepie wydającym, żeby skan znalazł pozycję. {@code issued}: ilość na
     * dokumencie, którą ekran wysyła przy pustym polu.
     */
    public record Item(String key, String ean, String name, String brand, String unit, List<String> codes,
            BigDecimal issued) {
    }

    /**
     * Policzone ilości: pozycja pominięta albo bez ilości = 0 (starsze aplikacje tak zapisują brak
     * towaru, więc ilość z dokumentu ekran wysyła jawnie). {@code extras}: towar, którego nie ma na liście MM, po
     * kodzie z kartoteki tego sklepu.
     */
    public record Submit(UUID noteId, UUID documentId, @NotNull @Size(max = 2000) List<@Valid @NotNull Line> lines,
            @Size(max = 200) List<@Valid @NotNull Extra> extras) {

        public record Line(@NotBlank @Size(max = 20) String key,
                @DecimalMin(value = "0", message = "Ilość nie może być ujemna")
                @Digits(integer = 5, fraction = 3, message = QUANTITY) BigDecimal quantity,
                @Size(max = 300) String note) {
        }

        public record Extra(@NotBlank @Size(max = 20) String code,
                @NotNull @DecimalMin(value = "0", inclusive = false, message = "Ilość musi być większa od zera")
                @Digits(integer = 5, fraction = 3, message = QUANTITY) BigDecimal quantity,
                @Size(max = 300) String note) {
        }
    }

    /** Wynik: przyjęcie czeka na komputer albo ({@code confirmed}) ponowne liczenie dało tę samą ilość. */
    public record Result(UUID receiptId, boolean confirmed) {
    }
}
