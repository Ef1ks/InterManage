package com.intermanage.backend.delirecipe.dto;

import java.util.List;
import java.util.UUID;

/**
 * Wynik wgrania arkusza: dodane wyroby (do cofnięcia), pominięte (już były), ile dodanych ma nietypowe ilości
 * do sprawdzenia i ostrzeżenia z arkusza.
 */
public record RecipeImportResponse(int created, int skipped, int itemCount, int anomalyRecipes, List<String> skippedNames,
        List<String> warnings, List<UUID> recipeIds) {
}
