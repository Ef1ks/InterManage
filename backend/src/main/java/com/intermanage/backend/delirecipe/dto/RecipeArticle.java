package com.intermanage.backend.delirecipe.dto;

import java.math.BigDecimal;
import java.util.UUID;

/** Artykuł kartoteki, do którego przypięto nazwę wyrobu albo składnika ({@code linkId} = przypięcie). */
public record RecipeArticle(UUID linkId, UUID productId, String itm8, String ean, String name, String brand,
        BigDecimal salePrice) {
}
