package com.intermanage.backend.delirecipe.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.deliprice.dto.PriceCalculationSummary;

/** Wyrób ze składem. */
public record RecipeResponse(UUID id, String name, Integer sourceNumber, Integer cardCode, boolean onForm, BigDecimal batchYield,
        BigDecimal chamberTemperature, BigDecimal coreTemperature, BigDecimal mercalysFactor, Integer trialDays,
        Instant updatedAt, RecipeArticle article, List<RecipeItemResponse> items,
        /** Cena jak w kalkulatorze: VAT, marża docelowa (pusta = standardowa), własna cena 1 kg, praca. */
        short vatRate, BigDecimal targetMarkup, BigDecimal manualPrice, Integer laborMinutes, BigDecimal laborRate,
        /** Kalkulacja w Kalkulatorze cen (gdy wyrób ma artykuł) i uwaga, gdy nie da się jej prowadzić. */
        PriceCalculationSummary calculation, String calculationNote) {
}
