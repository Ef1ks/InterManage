package com.intermanage.backend.auth.service;

import java.time.Instant;

/** Wiadomości do użytkowników o ich koncie. Wysyła je {@code EmailAccountMailer}, w testach jest podmieniany. */
public interface AccountMailer {

    void sendActivationLink(String email, String displayName, String username, String activationLink,
            Instant expiresAt);

    /** Link do ustawienia nowego hasła („Nie pamiętasz hasła?”). */
    void sendPasswordResetLink(String email, String displayName, String username, String resetLink, Instant expiresAt);

    /** Kod weryfikacji dwuetapowej: logowanie albo potwierdzenie adresu przy włączaniu kodów na e-mail. */
    void sendTwoFactorCode(String email, String displayName, String code, boolean setup, Instant expiresAt);
}
