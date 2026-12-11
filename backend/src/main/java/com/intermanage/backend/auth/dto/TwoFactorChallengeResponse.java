package com.intermanage.backend.auth.dto;

import java.time.Instant;

import com.intermanage.backend.auth.entity.TwoFactorMethod;

/**
 * Hasło się zgadza, ale konto ma weryfikację dwuetapową: odpowiedź {@code 202} zamiast konta. {@code challenge}
 * wraca z kodem, {@code destination} to zakryty adres, na który poszedł kod (przy {@code EMAIL}).
 */
public record TwoFactorChallengeResponse(boolean twoFactorRequired, String challenge, TwoFactorMethod method,
        String destination, Instant expiresAt) {
}
