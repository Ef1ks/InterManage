package com.intermanage.backend.offer.dto;

import java.util.List;

/** Oferta z pozycjami; {@code photosPending}: część zdjęć sprawdza się jeszcze w tle. */
public record SupplierOfferResponse(SupplierOfferSummary offer, List<SupplierOfferLineResponse> lines,
        boolean photosPending) {
}
