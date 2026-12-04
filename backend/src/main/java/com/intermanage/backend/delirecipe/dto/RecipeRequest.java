package com.intermanage.backend.delirecipe.dto;

import java.math.BigDecimal;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** Nowy wyrób albo zmiana: parametry partii i cały skład (zastępuje dotychczasowy); {@code onForm} pusty = bez zmian. */
public record RecipeRequest(
        @NotBlank(message = "Podaj nazwę wyrobu") @Size(max = 200, message = "Nazwa do 200 znaków") String name,
        @Positive(message = "Ilość gotowego produktu musi być większa od zera")
        @Digits(integer = 9, fraction = 3, message = "Ilość do 3 miejsc po przecinku") BigDecimal batchYield,
        @DecimalMin(value = "-50", message = "Temperatura od -50") @DecimalMax(value = "400", message = "Temperatura do 400")
        @Digits(integer = 3, fraction = 1, message = "Temperatura do 1 miejsca po przecinku") BigDecimal chamberTemperature,
        @DecimalMin(value = "-50", message = "Temperatura od -50") @DecimalMax(value = "400", message = "Temperatura do 400")
        @Digits(integer = 3, fraction = 1, message = "Temperatura do 1 miejsca po przecinku") BigDecimal coreTemperature,
        @Positive(message = "Współczynnik musi być większy od zera")
        @Digits(integer = 8, fraction = 4, message = "Współczynnik do 4 miejsc po przecinku") BigDecimal mercalysFactor,
        @Min(value = 0, message = "Dni od 0") @Max(value = 3650, message = "Dni do 3650") Integer trialDays,
        Boolean onForm,
        /** Cena jak w kalkulatorze: VAT 0, 5, 8 albo 23 (pusty = bez zmian, nowy wyrób 5). */
        Short vatRate,
        /** Marża docelowa w procentach od sprzedaży brutto; pusta = standardowa. */
        @DecimalMin(value = "0", inclusive = false, message = "Marża musi być większa od zera")
        @Digits(integer = 3, fraction = 2, message = "Najwyżej 3 cyfry i 2 miejsca po przecinku") BigDecimal targetMarkup,
        /** Własna cena sprzedaży 1 kg zamiast wyliczonej. */
        @DecimalMin(value = "0", inclusive = false, message = "Cena musi być większa od zera")
        @Digits(integer = 8, fraction = 2, message = "Najwyżej 2 miejsca po przecinku") BigDecimal manualPrice,
        /** Czas pracy na partię w minutach i stawka zł/h; bez któregoś nie ma kosztu pracy. */
        @Min(value = 1, message = "Czas pracy co najmniej 1 minuta")
        @Max(value = 100000, message = "Za długi czas pracy") Integer laborMinutes,
        @DecimalMin(value = "0", inclusive = false, message = "Stawka musi być większa od zera")
        @Digits(integer = 8, fraction = 2, message = "Najwyżej 2 miejsca po przecinku") BigDecimal laborRate,
        @NotNull @Size(max = 200, message = "Najwyżej 200 składników") List<@Valid Item> items) {

    public record Item(
            @NotBlank(message = "Podaj nazwę składnika") @Size(max = 200, message = "Nazwa do 200 znaków") String name,
            @NotNull(message = "Podaj ilość") @Positive(message = "Ilość musi być większa od zera")
            @Digits(integer = 9, fraction = 3, message = "Ilość do 3 miejsc po przecinku") BigDecimal quantity,
            @NotBlank @Pattern(regexp = "kg|g|szt|l|ml", message = "Jednostka: kg, g, szt, l albo ml") String unit) {
    }
}
