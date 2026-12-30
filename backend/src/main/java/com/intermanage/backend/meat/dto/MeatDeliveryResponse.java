package com.intermanage.backend.meat.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Dokument WZ z pozycjami; {@code scanId} pusty, gdy wprowadzony bez skanu, {@code ksefInvoiceId}, gdy z faktury KSeF,
 * {@code scanPageTypes} = typy plików wszystkich stron skanu po kolei,
 * {@code batchNumber} = numer partii surowca z tej dostawy.
 */
public record MeatDeliveryResponse(UUID id, LocalDate deliveryDate, MeatSupplier supplier, String documentNumber,
        String batchNumber, UUID ksefInvoiceId, UUID scanId, String scanContentType,
        List<String> scanPageTypes, List<Line> lines, String createdBy, Instant createdAt, String updatedBy, Instant updatedAt, Instant deletedAt) {

    /** {@code article} pusty = sam zakup. */
    public record Line(UUID id, String documentName, String documentCode, BigDecimal unitPrice, MeatArticle article,
            boolean handwrittenCorrection, String note) {
    }
}
