package com.intermanage.backend.sales.dto;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Budżet rejonu w ustawieniach sklepu. Rejon bez ustawionego budżetu ma puste wartości.
 */
public record RegionBudgetResponse(
        String regionCode,
        String name,
        BigDecimal marginPercent,
        BigDecimal maxLossPercent,
        String updatedBy,
        Instant updatedAt) {
}
