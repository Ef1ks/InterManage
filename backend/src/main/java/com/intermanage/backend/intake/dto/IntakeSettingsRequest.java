package com.intermanage.backend.intake.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record IntakeSettingsRequest(
        @NotNull(message = "Podaj liczbę godzin") @Min(value = 1, message = "Najmniej 1 godzina")
        @Max(value = 168, message = "Najwyżej 168 godzin") Integer slaHours,
        @NotNull(message = "Podaj próg spadku ceny") @DecimalMin(value = "1", message = "Najmniej 1%")
        @DecimalMax(value = "99", message = "Najwyżej 99%") BigDecimal priceDropPercent,
        @NotNull(message = "Podaj próg marży") @DecimalMin(value = "0", message = "Najmniej 0%")
        @DecimalMax(value = "90", message = "Najwyżej 90%") BigDecimal freshMarginAlert) {
}
