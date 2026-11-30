package com.intermanage.backend.delirecipe.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Wyroby na formularzu karty HACCP: cała lista naraz, pozostałe wyroby sklepu schodzą z formularza. */
public record RecipeFormRequest(@NotNull @Size(max = 5000) List<UUID> ids) {
}
