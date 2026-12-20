package com.intermanage.backend.offer.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

/**
 * Progi zamawiacza w sklepie. {@code baseDiscountPercent}: o tyle tańszy od bazy towar z cadencier pokazuje się na
 * liście; {@code dealPercent}: o tyle tańszy od ostatniego zakupu towar jest przeceniony.
 */
public record OfferSettings(
        @NotNull(message = "Wpisz procent") @DecimalMin(value = "1", message = "Od 1 do 60%") @DecimalMax(value = "60", message = "Od 1 do 60%") BigDecimal baseDiscountPercent,
        @NotNull(message = "Wpisz procent") @DecimalMin(value = "1", message = "Od 1 do 60%") @DecimalMax(value = "60", message = "Od 1 do 60%") BigDecimal dealPercent) {

    public static final OfferSettings DEFAULT = new OfferSettings(BigDecimal.valueOf(15), BigDecimal.valueOf(20));
}
