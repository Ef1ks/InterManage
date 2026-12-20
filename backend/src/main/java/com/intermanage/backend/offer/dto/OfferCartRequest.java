package com.intermanage.backend.offer.dto;

import java.math.BigDecimal;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Pozycje koszyka: towar hurtowni i ilość w jednostce oferty (zwykle sztuki). */
public record OfferCartRequest(
        @NotEmpty(message = "Koszyk jest pusty") @Size(max = 2000, message = "Najwyżej 2000 pozycji naraz") List<@Valid @NotNull Item> items) {

    public record Item(@NotNull Long id,
            @NotNull(message = "Wpisz ilość") @DecimalMin(value = "0", inclusive = false, message = "Ilość musi być większa od zera") @Digits(integer = 7, fraction = 3, message = "Zła ilość") BigDecimal quantity) {
    }
}
