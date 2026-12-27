package com.intermanage.backend.product.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;

/**
 * Zatwierdzenie dopięcia kodu: artykuł z kartoteki sklepu i EAN z opakowania. {@code noDeposit}: towar bez kaucji
 * dopinany do artykułu z kaucją (kod dostaje pustą kaucję). {@code salePack}: opakowanie kodu („Opak. sprzedaż”, np.
 * 0,25 dla puszki z czteropaka), {@code priceFactor}: współczynnik ceny kodu promocyjnego (30… = 0,7); puste = bez
 * zmiany. {@code moved}: kod ma teraz inny artykuł i przenosi się tutaj (makro usuwa go tam w Mercalys, a gdy
 * osoba już to zrobiła, tylko dopina). {@code removal}: kod ma zniknąć z artykułu, a nie zostać dopięty.
 */
public record ProductCodeLinkRequest(
        @NotBlank(message = "Podaj artykuł") String itm8,
        @NotBlank(message = "Podaj kod EAN") String ean,
        Boolean noDeposit,
        @DecimalMin(value = "0.001", message = "Opakowanie musi być większe od zera")
        @DecimalMax(value = "9999", message = "Opakowanie jest za duże") BigDecimal salePack,
        @DecimalMin(value = "0.01", message = "Współczynnik ceny musi być większy od zera")
        @DecimalMax(value = "1", message = "Współczynnik ceny nie może być większy od 1") BigDecimal priceFactor,
        Boolean moved,
        Boolean removal) {

    public ProductCodeLinkRequest(String itm8, String ean, Boolean noDeposit) {
        this(itm8, ean, noDeposit, null, null, null, null);
    }
}
