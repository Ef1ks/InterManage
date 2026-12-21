package com.intermanage.backend.bakery.dto;

import java.math.BigDecimal;
import java.util.UUID;

import com.intermanage.backend.bakery.entity.BakeryScanMatch;

/**
 * Pozycja odczytana ze skanu WZ. {@code article}: przypięty artykuł ({@code null} = bez artykułu), {@code source}:
 * skąd go ma (model, zapamiętana nazwa dostawcy, wybór pracownika). {@code returnQuantity}: zwrot dopisany długopisem.
 */
public record BakeryScanLine(UUID id, String name, BigDecimal quantity, BigDecimal returnQuantity, String note,
        BakeryArticle article, BakeryScanMatch source) {
}
