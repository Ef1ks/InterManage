package com.intermanage.backend.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Nowe hasło z linku z maila. */
public record PasswordResetConfirmRequest(
        @NotBlank(message = "Brak tokenu z linku") String token,
        @NotBlank(message = "Podaj hasło")
        @Size(min = 8, max = 72, message = "Hasło musi mieć od 8 do 72 znaków") String newPassword) {
}
