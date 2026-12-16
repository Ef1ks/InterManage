package com.intermanage.backend.promotion.dto;

import java.math.BigDecimal;

/**
 * Artykuł z faktury do ustawienia promocji. {@code code}: kod do dopisania do promocji (EAN z kartoteki, bez niego
 * ITM8), {@code null} = pozycji nie ma w kartotece, wtedy {@code name} jest z faktury. {@code price}: cena netto
 * jednostki {@code unit} z faktury, {@code averagePrice}: średnia cena netto z {@code deliveries} innych przyjęć
 * ({@code null} bez nich).
 */
public record PromotionInvoiceArticle(String code, String itm8, String ean, String name, String brand,
        String invoiceName, String unit, BigDecimal quantity, BigDecimal price, BigDecimal averagePrice,
        int deliveries) {
}
