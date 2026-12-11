package com.intermanage.backend.auth.dto;

import jakarta.validation.constraints.NotBlank;

/** „Nie pamiętasz hasła?”: login albo adres e-mail konta. */
public record PasswordResetRequest(@NotBlank(message = "Podaj login lub e-mail") String login) {
}
