package com.intermanage.backend.intake.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Decyzje pracownika działu: {@code salePrice} = nowa cena (zmiana cen i cenówki), pusta = cena zostaje. */
public record FreshPriceDecisionRequest(
        @NotEmpty(message = "Zaznacz artykuły") @Size(max = 500) List<@Valid Item> items) {

    public record Item(@NotNull UUID id,
            @DecimalMin(value = "0.01", message = "Cena sprzedaży musi być większa od zera") BigDecimal salePrice) {
    }
}
