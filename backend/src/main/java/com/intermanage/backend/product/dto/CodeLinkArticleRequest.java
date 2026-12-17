package com.intermanage.backend.product.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

/** Ceny od pracownika do pliku CADBEZP artykułu, którego nie ma w Mercalys: zakup netto i sprzedaż brutto za sztukę. */
public record CodeLinkArticleRequest(
        @NotNull(message = "Podaj cenę zakupu")
        @DecimalMin(value = "0.01", message = "Cena zakupu musi być większa od zera")
        @Digits(integer = 8, fraction = 2, message = "Cena zakupu ma najwyżej 2 miejsca po przecinku")
        BigDecimal purchasePrice,
        @NotNull(message = "Podaj cenę sprzedaży")
        @DecimalMin(value = "0.01", message = "Cena sprzedaży musi być większa od zera")
        @Digits(integer = 8, fraction = 2, message = "Cena sprzedaży ma najwyżej 2 miejsca po przecinku")
        BigDecimal salePrice) {
}
