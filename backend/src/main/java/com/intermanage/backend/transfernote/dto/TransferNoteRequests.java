package com.intermanage.backend.transfernote.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Żądania zmian MM z aplikacji. */
public final class TransferNoteRequests {

    private static final String QUANTITY = "Ilość: najwyżej 5 cyfr i 3 miejsca po przecinku";

    private TransferNoteRequests() {
    }

    /** Artykuły po EAN-ie albo ITM8. */
    public record AddLines(@NotEmpty @Size(max = 500) List<@Valid @NotNull Item> items) {

        public record Item(@NotBlank @Size(max = 20) String code,
                @NotNull @Digits(integer = 5, fraction = 3, message = QUANTITY) BigDecimal quantity) {
        }
    }

    /** Zmiana linii: puste pole = bez zmian. {@code code}: wybrany artykuł (EAN albo ITM8). */
    public record ChangeLine(@Size(max = 20) String code,
            @Digits(integer = 5, fraction = 3, message = QUANTITY) BigDecimal quantity, Boolean removed) {
    }

    /** Dla kogo: zamówienie albo sam sklep. */
    public record ChangeTarget(UUID orderId, UUID storeId) {
    }

    /** MM drugiego sklepu: z aplikacji ({@code noteId}) albo z raportu dokumentów ({@code documentId}). */
    public record Source(UUID noteId, UUID documentId) {
    }

    /** „Wyjaśnione”: czego dotyczy (jedno id) i dlaczego ilości się różnią. */
    public record Explain(UUID noteId, UUID documentId, UUID receiptId,
            @NotBlank(message = "Napisz, skąd jest różnica") @Size(max = 500) String description) {
    }

    public record Approve(@Min(0) @Max(9) int copies) {
    }

    /** Wycofanie albo poprawa: ile ma zostać na MM ({@code quantity}, 0 = wycofane w całości). */
    public record Correct(UUID noteId, UUID documentId, @NotEmpty @Size(max = 2000) List<@Valid @NotNull Line> lines) {

        public record Line(@NotBlank @Size(max = 13) String itm8,
                @NotNull @Digits(integer = 5, fraction = 3, message = QUANTITY) BigDecimal quantity) {
        }
    }
}
