package com.intermanage.backend.bakery.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.intermanage.backend.bakery.entity.BakeryCorrectionStatus;

/**
 * Faktura weryfikacji; {@code pinned} = false: korekta dołączona sama, po fakturze, którą koryguje.
 * {@code correctionStatus}: czy po wysłaniu błędów do piekarni faktura czeka na korektę (od
 * {@code correctionRequestedAt}).
 */
public record BakeryInvoice(UUID id, String invoiceNumber, LocalDate issueDate, BigDecimal netAmount,
        boolean correction, boolean pinned, BakeryCorrectionStatus correctionStatus, Instant correctionRequestedAt) {
}
