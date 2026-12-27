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
        UUID documentId,
        String documentNumber,
        List<String> warnings,
        List<Line> lines,
        String computer,
        Integer queuePosition,
        Instant createdAt,
        Instant approvedAt) {

    /** Zamówienie garmażu, do którego należy MM. */
    public record Order(UUID id, String storeNumber, String storeName, LocalDate deliveryDate, boolean fulfilled) {
    }

    /**
     * {@code itm8} puste = artykuł do wyboru z {@code candidates}. {@code quantity} puste = nie wpisano ilości.
     * {@code readNote}: co sprawdzić na kartce. {@code orderedQuantity}: ile zamówiono, przy wycofaniu ile jest na MM, a
     * przy przyjęciu ile wydał drugi sklep ({@code sourceItm8} i {@code sourceEan}: jego artykuł).
     */
    public record Line(UUID id, TransferLineSource source, String itm8, String ean, String name, String unit,
            BigDecimal orderedQuantity, BigDecimal quantity, BigDecimal unitNet, String readName, String readNote,
            String sourceItm8, String sourceEan, boolean removed, List<Candidate> candidates) {
    }

    public record Candidate(String itm8, String ean, String name, String brand, String unit) {
    }
}
