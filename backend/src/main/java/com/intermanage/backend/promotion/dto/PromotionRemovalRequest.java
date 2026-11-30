package com.intermanage.backend.promotion.dto;

import java.time.LocalDate;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Oznaczenie, że oznaczenia promocji artykułu kończącej się {@code endDate} zdjęto z sali. */
public record PromotionRemovalRequest(@NotBlank @Size(max = 13) String itm8, @NotNull LocalDate endDate) {
}
