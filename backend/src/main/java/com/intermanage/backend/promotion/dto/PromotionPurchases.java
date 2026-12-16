package com.intermanage.backend.promotion.dto;

import java.math.BigDecimal;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** Ceny zakupu z tabeli wprowadzania danych do przeliczenia na sztukę. */
public record PromotionPurchases(@NotNull @Size(max = 2000) List<@Valid @NotNull Item> items) {

    /** {@code price}: cena netto jednostki {@code unit}, {@code name}: nazwa z faktury. */
    public record Item(@NotBlank String code, @NotBlank String itm8, String unit, String name,
            @NotNull @Positive BigDecimal price) {
    }

    /**
     * Cena netto sztuki i liczba sztuk w jednostce z faktury; {@code packSize} {@code null} = nie wiadomo, ile ich jest,
     * wtedy {@code price} to cena jednostki z faktury.
     */
    public record Piece(String code, BigDecimal price, Integer packSize) {
    }
}
