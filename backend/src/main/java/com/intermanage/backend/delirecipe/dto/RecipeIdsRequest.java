package com.intermanage.backend.delirecipe.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

public record RecipeIdsRequest(@NotEmpty @Size(max = 1000) List<UUID> ids) {
}
