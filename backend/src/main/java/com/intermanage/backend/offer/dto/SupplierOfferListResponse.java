package com.intermanage.backend.offer.dto;

import java.util.List;

/**
 * Hurtownie i ich ostatnie oferty. {@code inboxConfigured}: czy serwer ma ustawioną skrzynkę na oferty;
 * {@code unknownSenders}: nadawcy plików .txt spoza listy.
 */
public record SupplierOfferListResponse(boolean inboxConfigured, List<SupplierOfferSummary> offers,
        List<OfferSenderResponse> senders, List<UnknownOfferSender> unknownSenders, OfferSettings settings) {
}
