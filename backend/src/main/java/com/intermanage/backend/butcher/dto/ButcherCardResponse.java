package com.intermanage.backend.butcher.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Karta HACCP z wyrobami i rozchodem surowca i przypraw z numerami partii. */
public record ButcherCardResponse(UUID id, LocalDate productionDate, int missingBatches, List<Line> lines,
        String createdBy, Instant createdAt, String updatedBy, Instant updatedAt, Instant deletedAt) {

    /** {@code meatQuantity} = mięso pobrane do produkcji (kg), z receptury. */
    public record Line(UUID id, UUID recipeId, String name, Integer sourceNumber, BigDecimal productQuantity,
            BigDecimal meatQuantity, BigDecimal chamberTemperature, BigDecimal coreTemperature, Integer trialDays,
            String productionBatch, LocalDate expiryDate, int missingBatches, List<Item> items) {
    }

    /** {@code batchNumber} pusty = brak partii (składnik bez artykułu albo bez przyjęcia do dnia produkcji). */
    public record Item(UUID id, String name, boolean meat, BigDecimal quantity, String unit, String itm8,
            String productName, String batchNumber) {
    }
}
