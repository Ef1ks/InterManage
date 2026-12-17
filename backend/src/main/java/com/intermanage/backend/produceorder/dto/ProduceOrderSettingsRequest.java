package com.intermanage.backend.produceorder.dto;

import jakarta.validation.constraints.NotNull;

public record ProduceOrderSettingsRequest(@NotNull Boolean useStock) {
}
