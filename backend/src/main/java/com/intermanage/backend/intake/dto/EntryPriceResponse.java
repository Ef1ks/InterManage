package com.intermanage.backend.intake.dto;

import java.math.BigDecimal;

/**
 * Cena pozycji podglądu przeliczona po zmianie podrodziny albo sztuk w opakowaniu: {@code suggestedPrice} jak przy
 * tworzeniu podglądu (pusta, gdy nie ma z czego liczyć), {@code salePrice} cena do ustawienia (wyższa obecna zostaje),
 * {@code source} skąd.
 */
public record EntryPriceResponse(BigDecimal suggestedPrice, BigDecimal salePrice, String source) {
}
