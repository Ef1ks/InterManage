package com.intermanage.backend.assistant.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Artykuł, o który pytano, przy odpowiedzi asystenta: dane z karty artykułu z chwili odpowiedzi. {@code nomenclature}:
 * rejon › rodzina › podrodzina; {@code marginPercent}: marża z ceny sprzedaży i zakupu z kartoteki, od brutto.
 */
public record AssistantArticle(
        String itm8,
        String ean,
        String name,
        String brand,
        String supplier,
        String unit,
        Boolean active,
        BigDecimal stock,
        BigDecimal rotation,
        BigDecimal caseSize,
        BigDecimal salePrice,
        BigDecimal purchasePrice,
        BigDecimal vatPercent,
        BigDecimal marginPercent,
        BigDecimal promoPrice,
        LocalDate promoFrom,
        LocalDate promoTo,
        boolean cadencier,
        String nomenclature,
        LocalDateTime reportGeneratedAt) {
}
