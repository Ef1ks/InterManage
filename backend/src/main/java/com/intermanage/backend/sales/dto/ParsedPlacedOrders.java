package com.intermanage.backend.sales.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Raport zamówień z Mercalys; {@code lines}: każdy ITM8 raz, z sumą ilości większą od zera. */
public record ParsedPlacedOrders(
        String storeNumber,
        LocalDateTime generatedAt,
        LocalDate periodFrom,
        LocalDate periodTo,
        List<Line> lines) {

    public record Line(String itm8, String ean, BigDecimal quantity) {
    }
}
