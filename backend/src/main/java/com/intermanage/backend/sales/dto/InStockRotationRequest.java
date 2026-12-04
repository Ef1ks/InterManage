package com.intermanage.backend.sales.dto;

import java.util.List;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Artykuły (ITM8) z okna zamówienia. */
public record InStockRotationRequest(
        @NotNull @Size(max = 2000, message = "Najwyżej 2000 artykułów naraz") List<@NotNull String> itm8s) {
}
