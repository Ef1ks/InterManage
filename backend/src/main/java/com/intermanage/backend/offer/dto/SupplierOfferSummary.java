package com.intermanage.backend.offer.dto;

import java.time.Instant;
import java.util.UUID;

/** Oferta na liście: plik, nadawca maila, kiedy przyszła i ile ma pozycji. */
public record SupplierOfferSummary(UUID id, String fileName, String senderName, String senderEmail,
        Instant offeredAt, int lineCount) {
}
