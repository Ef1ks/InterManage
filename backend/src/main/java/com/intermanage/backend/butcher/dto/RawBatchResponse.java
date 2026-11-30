package com.intermanage.backend.butcher.dto;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Składnik receptur rzeźni z bieżącą partią: przypięty artykuł i najnowsze przyjęcie do dziś. Bez artykułu albo bez
 * przyjęcia partia jest pusta.
 */
public record RawBatchResponse(String nameKey, String name, int recipeCount, boolean meat, String itm8,
        String productName, String batchNumber, LocalDate deliveryDate, UUID deliveryId, String documentNumber,
        String supplierName) {
}
