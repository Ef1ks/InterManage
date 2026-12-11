package com.intermanage.backend.auth.dto;

import jakarta.validation.constraints.NotBlank;

/** Drugi krok logowania: krok z odpowiedzi na hasło i kod z aplikacji albo z maila. */
public record TwoFactorLoginRequest(
        @NotBlank(message = "Zaloguj się ponownie") String challenge,
        @NotBlank(message = "Podaj kod") String code) {
}
