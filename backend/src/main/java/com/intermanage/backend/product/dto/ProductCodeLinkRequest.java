package com.intermanage.backend.product.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * Zatwierdzenie dopięcia kodu: artykuł z kartoteki sklepu i EAN z opakowania. {@code noDeposit}: towar bez kaucji
 * dopinany do artykułu z kaucją (kod dostaje pustą kaucję).
 */
public record ProductCodeLinkRequest(
        @NotBlank(message = "Podaj artykuł") String itm8,
        @NotBlank(message = "Podaj kod EAN") String ean,
        Boolean noDeposit) {
}
