package com.intermanage.backend.offer.dto;

import java.math.BigDecimal;
import java.util.UUID;

/** Towar z koszyka według dzisiejszej oferty; {@code available}: {@code false} = hurtownia już go nie ma. */
public record OfferCartLine(Long id, UUID senderId, String senderName, boolean available, String name, String ean,
        String supplierCode, String unit, BigDecimal packSize, BigDecimal vatRate, BigDecimal netPrice) {
}
