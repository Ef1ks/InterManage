package com.intermanage.backend.deliprice.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.deliprice.entity.CalculationMode;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Kalkulacja z kreatora dla gotowego wyrobu {@code productId} z kartoteki, a dla wyrobu, którego jeszcze nie ma
 * w kartotece, bez {@code productId} i z nazwą {@code name}. {@code batchYield} (kg wyrobu z przepisu)
 * jest wymagane przy {@code PER_BATCH}. Ilości w jednostce produktu z kartoteki (kg, L, szt.). {@code vatRate}
 * w procentach: 0, 5, 8 albo 23.
 */
public record PriceCalculationRequest(
        UUID productId,
        /** Nazwa nowego wyrobu spoza kartoteki; przy {@code productId} pomijana (nazwa idzie z kartoteki). */
        @Size(max = 150, message = "Najwyżej 150 znaków") String name,
        @NotNull(message = "Wybierz, jak wpisujesz skład") CalculationMode mode,
        @DecimalMin(value = "0", inclusive = false, message = "Podaj, ile kg wychodzi z przepisu")
        @Digits(integer = 9, fraction = 3, message = "Najwyżej 3 miejsca po przecinku") BigDecimal batchYield,
        @NotNull(message = "Wybierz stawkę VAT") Short vatRate,
        /** Marża docelowa w procentach od sprzedaży brutto; {@code null} = standardowa. */
        @DecimalMin(value = "0", inclusive = false, message = "Marża musi być większa od zera")
        @Digits(integer = 3, fraction = 2, message = "Najwyżej 3 cyfry i 2 miejsca po przecinku") BigDecimal targetMarkup,
        /** Własna cena sprzedaży 1 kg (wyrób na sztuki: sztuki) zamiast wyliczonej; {@code null} = cena wyliczona. */
        @DecimalMin(value = "0", inclusive = false, message = "Cena musi być większa od zera")
        @Digits(integer = 8, fraction = 2, message = "Najwyżej 2 miejsca po przecinku") BigDecimal manualPrice,
        @NotNull @Size(max = 200, message = "Najwyżej 200 składników") List<@Valid Item> items,
        /** Czas pracy w minutach (na przepis, przy składzie na 1 kg na 1 kg); bez czasu albo stawki nie ma kosztu pracy. */
        @Min(value = 1, message = "Czas pracy co najmniej 1 minuta")
        @Max(value = 100000, message = "Za długi czas pracy") Integer laborMinutes,
        @DecimalMin(value = "0", inclusive = false, message = "Stawka musi być większa od zera")
        @Digits(integer = 8, fraction = 2, message = "Najwyżej 2 miejsca po przecinku") BigDecimal laborRate,
        /** Wyrób na sztuki: ile sztuk wychodzi z 1 kg albo z całego przepisu; {@code null} = na wagę. */
        @DecimalMin(value = "0", inclusive = false, message = "Podaj, ile sztuk wychodzi")
        @Digits(integer = 9, fraction = 3, message = "Najwyżej 3 miejsca po przecinku") BigDecimal pieceCount) {

    public record Item(
            @NotNull UUID productId,
            @NotNull(message = "Podaj ilość")
            @DecimalMin(value = "0", inclusive = false, message = "Ilość musi być większa od zera")
            @Digits(integer = 9, fraction = 3, message = "Najwyżej 3 miejsca po przecinku") BigDecimal quantity,
            /**
             * Średnia waga 1 sztuki w kg dla składnika liczonego na sztuki; zapamiętywana dla produktu w sklepie,
             * {@code null} ją czyści. Przy innych jednostkach pomijana.
             */
            @DecimalMin(value = "0", inclusive = false, message = "Waga sztuki musi być większa od zera")
            @Digits(integer = 7, fraction = 3, message = "Najwyżej 3 miejsca po przecinku") BigDecimal pieceWeight) {
    }
}
