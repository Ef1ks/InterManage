package com.intermanage.backend.auth.dto;

import java.time.Instant;

import com.intermanage.backend.auth.entity.TwoFactorMethod;

/**
 * Weryfikacja dwuetapowa konta (Moje konto): {@code method} {@code null} = wyłączona. {@code email} to adres konta
 * (kody na e-mail wymagają adresu).
 */
public record TwoFactorStatusResponse(TwoFactorMethod method, Instant enabledAt, String email) {
}
