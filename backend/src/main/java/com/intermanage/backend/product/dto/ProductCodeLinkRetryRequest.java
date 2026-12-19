package com.intermanage.backend.product.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** „Ponów wszystkie”: nieudane dopięcia kodów jednym makrem. */
public record ProductCodeLinkRetryRequest(
        @NotEmpty(message = "Podaj zlecenia")
        @Size(max = 50, message = "Naraz można ponowić najwyżej 50 kodów")
        List<@NotNull UUID> ids) {
}
