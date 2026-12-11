package com.intermanage.backend.portal.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Logowanie sklepu do portalu WWW. Puste {@code password} zostawia zapisane hasło (hasło nie wraca do przeglądarki). */
public record PortalSettingsRequest(@NotBlank(message = "Podaj login do portalu") @Size(max = 100) String login,
        @Size(max = 200) String password, boolean enabled) {
}
