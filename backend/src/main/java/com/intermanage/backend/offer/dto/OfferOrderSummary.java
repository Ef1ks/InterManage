package com.intermanage.backend.offer.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Zamówienie w historii. */
public record OfferOrderSummary(UUID id, UUID senderId, String senderName, Instant orderedAt, String orderedByName,
        int lineCount, BigDecimal netTotal, BigDecimal grossTotal) {
}
