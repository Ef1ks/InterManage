package com.intermanage.backend.intake.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Artykuł z przyjęcia warzyw albo mięsa do ustawienia ceny. {@code marginBefore}: marża starej ceny sprzedaży przy
 * nowej cenie zakupu; {@code belowAlert}: poniżej progu (było powiadomienie). {@code canDecide}: ta osoba ustawia
 * cenę (pracownik przypisany do dostawcy albo EDIT).
 */
public record FreshPriceResponse(UUID id, UUID deliveryId, String supplierName, String documentNumber,
        Instant deliveredAt, String itm8, String ean, String name, BigDecimal purchasePrice, BigDecimal vatPercent,
        BigDecimal salePriceBefore, BigDecimal marginBefore, BigDecimal marginAlert, boolean belowAlert,
        String status, BigDecimal newSalePrice, String doneBy, Instant doneAt, String assignee, boolean canDecide) {
}
