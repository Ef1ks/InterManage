package com.intermanage.backend.auth.dto;

/** Konto, któremu link z maila ustawi nowe hasło. */
public record PasswordResetCheckResponse(String username, String displayName) {
}
