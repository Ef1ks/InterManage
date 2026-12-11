package com.intermanage.backend.product.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** Przecena zlecona na komputer sklepu; {@code agentId}: wybrany komputer (pusty = wybiera serwer). */
public record PriceMarkdownMacroRequest(
        @NotBlank String itm8,
        @NotNull @Positive @Digits(integer = 10, fraction = 2) BigDecimal newPrice,
        @NotNull LocalDate validFrom,
        @NotNull LocalDate validTo,
        UUID agentId) {
}
