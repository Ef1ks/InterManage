package com.intermanage.backend.transfernote.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.transfernote.entity.TransferLineSource;
import com.intermanage.backend.transfernote.entity.TransferNoteKind;

/**
 * MM z aplikacji. {@code status}: DRAFT (szkic), WAITING, RUNNING, DONE, FAILED (makro stanęło), CANCELLED.
 * {@code countedByName}: magazynier, który przeliczył przyjęcie. {@code recount}: ponowne liczenie, więc ilości linii
 * są zmianami ze znakiem wobec {@code orderedQuantity}. {@code withdrawal}: szkic wycofania MM, której drugi sklep
 * jeszcze nie przeliczył, więc tylko w całości. {@code authorName}: osoba albo kolektor.
 * {@code receiptCorrection}: korekta przyjęcia bez wydania, zawsze w całości.
 * {@code forReceipt}: wydanie do towaru, który drugi sklep już przyjął, więc sklepu nie można zmienić.
 * {@code fileName} puste = nie ma plików do pobrania (szkic albo przyjęcie, na którym nic nie przyszło).
 * {@code enteredAt}: „Wprowadzone ręcznie”, bez makra ({@code documentChosen}: dokument z Mercalys wskazała osoba).
 * {@code warnings}: co sprawdzić przed utworzeniem (tylko szkic). {@code documentNumber}: numer z raportu dokumentów.
 */
public record TransferNoteResponse(
        UUID id,
        TransferNoteKind kind,
        String status,
        String failure,
        UUID targetStoreId,
        String targetName,
        Order order,
        String orderMessage,
        LocalDate deliveryDate,
        UUID sourceNoteId,
        UUID sourceDocumentId,
        String sourceNumber,
        Integer copies,
        String fileName,
        UUID documentId,
        String documentNumber,
        boolean recount,
        boolean withdrawal,
        boolean receiptCorrection,
        boolean forReceipt,
        String authorName,
        UUID countedById,
        String countedByName,
        Instant countedAt,
        List<String> warnings,
        List<Line> lines,
        String computer,
        Integer queuePosition,
        Instant createdAt,
        Instant approvedAt,
        Instant enteredAt,
        boolean documentChosen) {

    /** Zamówienie garmażu, do którego należy MM. */
    public record Order(UUID id, String storeNumber, String storeName, LocalDate deliveryDate, boolean fulfilled) {
    }

    /**
     * {@code itm8} puste = artykuł do wyboru z {@code candidates}. {@code quantity} puste = nie wpisano ilości.
     * {@code readNote}: co sprawdzić na kartce. {@code orderedQuantity}: ile zamówiono, przy wycofaniu ile jest na MM, a
     * przy przyjęciu ile wydał drugi sklep ({@code sourceItm8} i {@code sourceEan}: jego artykuł).
     * {@code countedQuantity}: ile policzył magazynier, {@code changedByName}: kto to potem poprawił.
     */
    public record Line(UUID id, TransferLineSource source, String itm8, String ean, String name, String brand,
            String unit, BigDecimal orderedQuantity, BigDecimal quantity, BigDecimal unitNet, String readName,
            String readNote, String sourceItm8, String sourceEan, BigDecimal countedQuantity, String countNote,
            String changedByName, Instant changedAt, boolean removed, List<Candidate> candidates) {
    }

    public record Candidate(String itm8, String ean, String name, String brand, String unit) {
    }
}
