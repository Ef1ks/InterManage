package com.intermanage.backend.auth.dto;

import jakarta.validation.constraints.NotBlank;

/** Zmiana zabezpieczeń konta wymaga obecnego hasła. */
public record CurrentPasswordRequest(@NotBlank(message = "Podaj obecne hasło") String currentPassword) {
}
