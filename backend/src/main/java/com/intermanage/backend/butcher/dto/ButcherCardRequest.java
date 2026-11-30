package com.intermanage.backend.butcher.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Karta z formularza: dzień produkcji i wyprodukowane wyroby z ilością gotowego wyrobu (kg). Temperatury puste = z
 * receptury.
 */
public record ButcherCardRequest(
        @NotNull(message = "Podaj datę produkcji") LocalDate productionDate,
        @NotEmpty(message = "Karta nie ma wyrobów") @Size(max = 300, message = "Najwyżej 300 wyrobów")
        List<@Valid Line> lines) {

    public record Line(
            @NotNull UUID recipeId,
            @NotNull(message = "Podaj ilość gotowego wyrobu") @Positive(message = "Ilość musi być większa od zera")
            @Digits(integer = 9, fraction = 3, message = "Ilość do 3 miejsc po przecinku") BigDecimal quantity,
            @DecimalMin(value = "-50", message = "Temperatura od -50") @DecimalMax(value = "400", message = "Temperatura do 400")
            @Digits(integer = 3, fraction = 1, message = "Temperatura do 1 miejsca po przecinku") BigDecimal chamberTemperature,
            @DecimalMin(value = "-50", message = "Temperatura od -50") @DecimalMax(value = "400", message = "Temperatura do 400")
            @Digits(integer = 3, fraction = 1, message = "Temperatura do 1 miejsca po przecinku") BigDecimal coreTemperature) {
    }
}
