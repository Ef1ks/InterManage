package com.intermanage.backend.delirecipe.dto;

import java.math.BigDecimal;
import java.util.UUID;

import com.intermanage.backend.deliprice.dto.PriceProductResponse;

/**
 * Składnik wyrobu; {@code article} pusty = nazwa nie jest przypięta do artykułu, {@code anomaly} = opis nietypowej
 * ilości do sprawdzenia, {@code price} = cena artykułu (zapamiętana w kalkulacji albo aktualna), pusta bez artykułu.
 */
public record RecipeItemResponse(UUID id, String name, BigDecimal quantity, String unit, RecipeArticle article,
        String anomaly, PriceProductResponse price) {
}
