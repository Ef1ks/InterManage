package com.intermanage.backend.delirecipe.dto;

/** Składnik ze wszystkich wyrobów: nazwa, w ilu wyrobach jest i przypięty artykuł. */
public record IngredientResponse(String nameKey, String name, int recipeCount, RecipeArticle article) {
}
