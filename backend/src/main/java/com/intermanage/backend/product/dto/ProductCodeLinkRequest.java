package com.intermanage.backend.product.dto;

import jakarta.validation.constraints.NotBlank;

/** Zatwierdzenie dopięcia kodu: artykuł z kartoteki sklepu i EAN z opakowania. */
public record ProductCodeLinkRequest(
        @NotBlank(message = "Podaj artykuł") String itm8,
        @NotBlank(message = "Podaj kod EAN") String ean) {
}
