package com.intermanage.backend.offer.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Towar u jednej hurtowni. {@code id} idzie do koszyka; {@code previousNetPrice}: cena sprzed ostatniej zmiany.
 * {@code piecePrice}: cena za sztukę, {@code pieces}: za tyle sztuk jest {@code netPrice} (puste: za kilogram).
 */
public record OfferPriceResponse(Long id, UUID senderId, String senderName, String supplierCode, String unit,
        BigDecimal netPrice, BigDecimal packSize, BigDecimal salePriceGross, BigDecimal previousNetPrice,
        Instant priceChangedAt, BigDecimal piecePrice, Integer pieces) {
}
