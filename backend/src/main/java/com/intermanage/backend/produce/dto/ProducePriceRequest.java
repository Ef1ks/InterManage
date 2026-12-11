package com.intermanage.backend.produce.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** „Zmień ceny”: pozycje z wpisaną ceną (puste pole nigdzie nie idzie, więc go tu nie ma). */
public record ProducePriceRequest(
        @NotNull @Size(min = 1, max = 2000, message = "Wpisz cenę przy co najmniej jednej pozycji")
        List<@Valid Item> items) {

    public record Item(
            @NotNull UUID lineId,
            @NotNull @DecimalMin(value = "0.01", message = "Cena musi być większa od zera")
            @DecimalMax(value = "99999.99", message = "Za wysoka cena") BigDecimal price) {
    }
}
