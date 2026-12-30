package com.intermanage.backend.transfernote.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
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

    /** MM między sklepami: z aplikacji ({@code noteId}) albo z raportu dokumentów ({@code documentId}). */
    public record Source(UUID noteId, UUID documentId) {
    }

    /** „Nie zgadzam się”: co trzeba przeliczyć jeszcze raz. */
    public record Dispute(UUID noteId, UUID documentId,
            @NotBlank(message = "Napisz, co się nie zgadza") @Size(max = 500) String description) {
    }

    /**
     * Gotowa MM od razu: dla kogo ({@code storeId} albo zamówienie garmażu) i co. Ten sam artykuł w kilku wierszach
     * sumuje się. {@code again}: kolejna MM do zamówienia, które już jedną ma. {@code documentId} i {@code separate} jak w
     * {@link Approve}. {@code orderItems}: ilości wszystkich pozycji zamówienia, także 0 = nie pojechała; bez nich
     * zamówienie bierze ilości z linii MM.
     */
    public record Issue(UUID storeId, UUID orderId, @Min(0) @Max(9) int copies,
            @NotEmpty @Size(max = 2000) List<@Valid @NotNull IssueLine> lines, Boolean again, UUID documentId,
            Boolean separate, @Size(max = 2000) List<@Valid @NotNull OrderItem> orderItems) {
    }

    public record OrderItem(@NotNull UUID id, @NotNull @DecimalMin(value = "0", message = "Ilość nie może być ujemna")
            @Digits(integer = 5, fraction = 3, message = QUANTITY) BigDecimal quantity) {
    }

    public record IssueLine(@NotBlank @Size(max = 20) String code,
            @NotNull @Digits(integer = 5, fraction = 3, message = QUANTITY) BigDecimal quantity) {
    }

    /** „Wyjaśnione”: czego dotyczy (jedno id) i dlaczego ilości się różnią. */
    public record Explain(UUID noteId, UUID documentId, UUID receiptId,
            @NotBlank(message = "Napisz, skąd jest różnica") @Size(max = 500) String description) {
    }

    /**
     * Gdy w Mercalys jest już dokument z tym samym towarem, osoba mówi, czy to ta sama MM ({@code documentId}, wtedy bez
     * makra), czy nowa ({@code separate}).
     */
    public record Approve(@Min(0) @Max(9) int copies, UUID documentId, Boolean separate) {

        public Approve(int copies) {
            this(copies, null, null);
        }
    }

    /**
     * Przyjęcie bez liczenia: MM drugiego sklepu ({@code noteId} albo {@code documentId}) i dokument, którym weszła do
     * Mercalys. Bez dokumentu tylko zaległa, z opisem.
     */
    public record Confirm(UUID noteId, UUID documentId, UUID receiptDocumentId, @Size(max = 500) String description) {
    }

    /** „To ta MM”: przyjęcie bez wydania i MM drugiego sklepu ({@code noteId} albo {@code documentId}). */
    public record Link(@NotNull UUID receiptId, UUID noteId, UUID documentId) {
    }

    /** „Ruch wewnątrz sklepu”: MM, która nie ma drugiego sklepu. */
    public record InStore(@NotBlank(message = "Napisz, co to za ruch w sklepie") @Size(max = 500) String description) {
    }

    /** Sklep, dla którego była MM wystawiona prosto w Mercalys, albo ten, od którego był przyjęty towar. */
    public record AssignStore(@NotNull(message = "Wybierz sklep") UUID storeId) {
    }

    /** Wycofanie albo poprawa: ile ma zostać na MM ({@code quantity}, 0 = wycofane w całości). */
    public record Correct(UUID noteId, UUID documentId, @NotEmpty @Size(max = 2000) List<@Valid @NotNull Line> lines) {

        public record Line(@NotBlank @Size(max = 13) String itm8,
                @NotNull @Digits(integer = 5, fraction = 3, message = QUANTITY) BigDecimal quantity) {
        }
    }
}
