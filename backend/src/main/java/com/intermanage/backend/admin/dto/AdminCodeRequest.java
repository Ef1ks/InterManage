package com.intermanage.backend.admin.dto;

import jakarta.validation.constraints.NotBlank;

/** Kod z aplikacji uwierzytelniającej (6 cyfr). */
public record AdminCodeRequest(@NotBlank(message = "Podaj kod z aplikacji") String code) {
}
