package com.intermanage.backend.delirecipe.dto;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Wyrób na liście: parametry, liczba składników, ile z nich nie ma artykułu i ile ma nietypową ilość; {@code cardCode}
 * to numer kodu na formularzu karty HACCP (W + numer), {@code onForm} = stoi na formularzu.
 */
public record RecipeSummary(UUID id, String name, Integer sourceNumber, Integer cardCode, boolean onForm, BigDecimal batchYield,
        BigDecimal chamberTemperature, BigDecimal coreTemperature, Integer trialDays, int itemCount,
        int unlinkedItemCount, int anomalyCount, RecipeArticle article) {
}
