package com.intermanage.backend.plucard.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Artykuły z listy PLU na kodzie priorytetowym (ITM8 kart). */
public record PluPriorityRequest(
        @NotEmpty(message = "Zaznacz artykuły") @Size(max = 1000) List<@NotBlank String> itm8s) {

    /** Zlecenie na komputer sklepu ({@code agentId} puste = wybiera serwer). */
    public record Remote(@NotEmpty(message = "Zaznacz artykuły") @Size(max = 1000) List<@NotBlank String> itm8s,
            UUID agentId) {

        public PluPriorityRequest chosen() {
            return new PluPriorityRequest(itm8s);
        }
    }

    public record Automatic(@NotNull Boolean enabled) {
    }

    public record Runs(@NotEmpty @Size(max = 1000) List<@NotNull UUID> ids) {
    }
}
