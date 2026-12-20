package com.intermanage.backend.offer.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Ostatnia oferta hurtowni i co zmieniła w katalogu. {@code partial}: plik był dużo krótszy niż zwykle, więc niczego
 * nie wyłączył.
 */
public record SupplierOfferSummary(UUID id, UUID senderId, String senderName, Instant offeredAt, int lineCount,
        Integer newCount, Integer deactivatedCount, Integer priceChangedCount, boolean partial) {
}
