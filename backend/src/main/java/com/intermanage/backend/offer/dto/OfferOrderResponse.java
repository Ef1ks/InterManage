package com.intermanage.backend.offer.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Zamówienie i jego sprzedaż. Dostawa to pierwsze przyjęcie towaru spoza bazy po złożeniu zamówienia, a sprzedaż liczy
 * się od jej dnia. {@code soldPercent} pozycji: sprzedaż do przyjętej ilości, najwyżej 100.
 */
public record OfferOrderResponse(OfferOrderSummary order, List<Line> lines, int deliveredLines, BigDecimal soldGross,
        BigDecimal soldMargin) {

    public record Line(int position, String name, String ean, String supplierCode, String unit, BigDecimal quantity,
            BigDecimal packSize, BigDecimal netPrice, BigDecimal vatRate, String itm8, BigDecimal stock,
            LocalDate deliveredOn, BigDecimal deliveredQuantity, BigDecimal soldQuantity, BigDecimal soldGross,
            BigDecimal soldMargin, BigDecimal soldPercent) {
    }
}
