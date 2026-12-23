package com.intermanage.backend.intake.dto;

import com.intermanage.backend.intake.entity.DeliveryCategory;

import jakarta.validation.constraints.NotNull;

/** Przeniesienie dostawy do innej kategorii. */
public record DeliveryCategoryRequest(@NotNull(message = "Wybierz kategorię dostawy") DeliveryCategory category) {
}
