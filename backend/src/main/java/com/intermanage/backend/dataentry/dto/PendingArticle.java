package com.intermanage.backend.dataentry.dto;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Artykuł już wprowadzony do programu sklepu (wczytanie pliku nowych artykułów potwierdził pracownik albo makro), którego
 * nie ma jeszcze w kartotece: czeka na kolejny raport. Nie ma ITM8, więc rozpoznaje się go po EAN-ie.
 */
public record PendingArticle(
        String ean,
        String name,
        String brand,
        String unit,
        BigDecimal netContent,
        BigDecimal purchasePrice,
        BigDecimal vatPercent,
        BigDecimal salePrice,
        String subfamilyCode,
        String supplierName,
        String invoiceNumber,
        Instant createdAt) {
}
