package com.intermanage.backend.auth.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.ActivationToken;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.ActivationTokenRepository;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.exception.ApiException;

/** Linki aktywacyjne dla zaproszonych pracowników: jednorazowe, ważne {@code app.auth.activation-ttl}. */
@Service
public class ActivationService {

    private static final SecureRandom RANDOM = new SecureRandom();

    static final String USED_MESSAGE = "Ten link aktywacyjny został już wykorzystany. Zaloguj się swoim loginem i hasłem.";

    private final ActivationTokenRepository tokens;
    private final AccountMailer mailer;
    private final String frontendUrl;
    private final Duration ttl;

    public ActivationService(ActivationTokenRepository tokens, AccountMailer mailer,
            @Value("${app.frontend-url}") String frontendUrl,
            @Value("${app.auth.activation-ttl}") Duration ttl) {
        this.tokens = tokens;
        this.mailer = mailer;
        this.frontendUrl = frontendUrl.replaceAll("/+$", "");
        this.ttl = ttl;
    }

    /** Unieważnia poprzednie linki użytkownika i wysyła nowy. */
    @Transactional
    public void sendActivationLink(AppUser user) {
        tokens.deleteByUserId(user.getId());

        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        ActivationToken saved = tokens.save(new ActivationToken(user, hash(token), Instant.now().plus(ttl)));

        mailer.sendActivationLink(user.getEmail(), user.getDisplayName(), user.getUsername(),
                frontendUrl + "/aktywacja?token=" + token, saved.getExpiresAt());
    }

    /**
     * Loguje użytkownika z linku, który potem musi ustawić hasło. Link działa (do wygaśnięcia) aż do ustawienia
     * hasła, bo dopiero to kończy aktywację: wcześniej zużyty link zostawiał konto bez hasła i bez sposobu wejścia,
     * gdy ktoś zamknął stronę przed ustawieniem hasła albo skaner poczty otworzył link przed pracownikiem.
     */
    @Transactional
    public AppUser activate(String token) {
        Instant now = Instant.now();
        ActivationToken found = tokens.findByTokenHash(hash(token)).orElse(null);
        // Ponowne wejście w link po ustawieniu hasła: konto już jest aktywne, front prowadzi na stronę główną.
        if (found != null && !found.getUser().isPendingActivation()) {
            throw ApiException.conflict(USED_MESSAGE);
        }
        ActivationToken activation = Optional.ofNullable(found)
                .filter(t -> !t.isExpired(now))
                .filter(t -> t.getUser().isEnabled())
                .orElseThrow(() -> ApiException.badRequest(
                        "Link aktywacyjny jest nieprawidłowy, wygasł albo został już użyty. "
                                + "Poproś właściciela o wysłanie nowego."));
        // Link nie jest zużywany: po przypisaniu sklepu przez właściciela zadziała ponownie.
        if (!AppUserPrincipal.hasStoreAccess(activation.getUser())) {
            throw new ApiException(HttpStatus.FORBIDDEN, AuthService.NO_STORE_MESSAGE);
        }
        activation.markUsed(now);
        return activation.getUser();
    }

    @Transactional
    public void revokeLinks(AppUser user) {
        tokens.deleteByUserId(user.getId());
    }

    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
