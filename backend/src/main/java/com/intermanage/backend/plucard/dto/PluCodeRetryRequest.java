package com.intermanage.backend.plucard.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** „Ponów wszystkie”: nieudane zlecenia kodów PLU jednym makrem. */
public record PluCodeRetryRequest(
        @NotEmpty(message = "Podaj zlecenia")
        @Size(max = 50, message = "Naraz można ponowić najwyżej 50 kodów PLU")
        List<@NotNull UUID> ids) {
}
