package com.intermanage.backend.offer.dto;

import java.math.BigDecimal;

/**
 * Pozycja oferty. {@code article}: artykuł z kartoteki sklepu (pusty = nowy towar). {@code photoUrl} pusty:
 * zdjęcia nie ma albo jeszcze nie sprawdzone ({@code photoChecked}).
 */
public record SupplierOfferLineResponse(int position, String name, String ean, String supplierCode,
        BigDecimal vatRate, String unit, BigDecimal netPrice, BigDecimal packSize, BigDecimal salePriceGross,
        boolean deposit, OfferCatalogArticle article, boolean photoChecked, String photoUrl,
        String photoThumbnailUrl) {
}
