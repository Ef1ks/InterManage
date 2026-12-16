package com.intermanage.backend.promotion.dto;

import java.math.BigDecimal;

/**
 * Artykuł z faktury do ustawienia promocji. {@code code}: kod do dopisania do promocji (EAN z kartoteki, bez niego
 * ITM8), {@code null} = pozycji nie ma w kartotece, wtedy {@code name} jest z faktury. {@code price}: cena netto
 * sztuki z faktury, {@code packSize}: sztuk w jednostce {@code unit} ({@code null} = nie wiadomo, wtedy {@code price}
 * to cena tej jednostki), {@code averagePrice}: średnia cena netto z {@code deliveries} innych przyjęć
 * ({@code null} bez nich).
 */
public record PromotionInvoiceArticle(String code, String itm8, String ean, String name, String brand,
        String invoiceName, String unit, BigDecimal quantity, BigDecimal price, Integer packSize,
        BigDecimal averagePrice, int deliveries) {
}
