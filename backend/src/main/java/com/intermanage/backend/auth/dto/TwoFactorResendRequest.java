package com.intermanage.backend.auth.dto;

import jakarta.validation.constraints.NotBlank;

/** „Wyślij kod ponownie” przy kodach na e-mail. */
public record TwoFactorResendRequest(@NotBlank(message = "Zaloguj się ponownie") String challenge) {
}
