package com.intermanage.backend.auth.dto;

import jakarta.validation.constraints.NotBlank;

/** Kod potwierdzający włączenie weryfikacji (z aplikacji albo z maila). */
public record TwoFactorCodeRequest(@NotBlank(message = "Podaj kod") String code) {
}
