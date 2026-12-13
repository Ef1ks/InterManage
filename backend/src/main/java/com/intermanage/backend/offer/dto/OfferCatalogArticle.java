package com.intermanage.backend.offer.dto;

import java.math.BigDecimal;

/** Artykuł z kartoteki sklepu o tym samym EAN-ie (też multikod albo dawna para). */
public record OfferCatalogArticle(String itm8, String name, BigDecimal purchasePrice, BigDecimal salePrice,
        BigDecimal stock, boolean inLastReport) {
}
