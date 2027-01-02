package com.intermanage.backend.layout.dto;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/** {@code storeId} puste = nadpisanie we wszystkich sklepach. */
public record PageLayoutRequest(UUID storeId, @NotNull @Valid PageLayoutContent content) {
}
