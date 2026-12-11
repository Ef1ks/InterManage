package com.intermanage.backend.auth.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.dto.PasswordResetCheckResponse;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.entity.PasswordResetToken;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.repository.PasswordResetTokenRepository;
import com.intermanage.backend.auth.security.RequestLimits;
import com.intermanage.backend.common.exception.ApiException;

/**
 * „Nie pamiętasz hasła?” na ekranie logowania: link z maila (ważny {@code app.auth.password-reset-ttl}, jednorazowy)
 * do ustawienia nowego hasła. Odpowiedź na prośbę jest zawsze taka sama, żeby nie zdradzała, które konta istnieją
 * i które mają adres e-mail. Nowe hasło wylogowuje konto ze wszystkich urządzeń i nie loguje (drugi krok logowania
 * dalej obowiązuje).
 */
@Service
public class PasswordResetService {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    static final String INVALID_MESSAGE =
            "Link do nowego hasła jest nieprawidłowy, wygasł albo został już użyty. Poproś o nowy na ekranie logowania.";

    private final PasswordResetTokenRepository tokens;
    private final AppUserRepository users;
    private final AccountMailer mailer;
    private final ActivationService activation;
    private final PasswordEncoder passwordEncoder;
    private final RequestLimits limits;
    private final String frontendUrl;
    private final Duration ttl;

    public PasswordResetService(PasswordResetTokenRepository tokens, AppUserRepository users, AccountMailer mailer,
            ActivationService activation, PasswordEncoder passwordEncoder, RequestLimits limits,
            @Value("${app.frontend-url}") String frontendUrl,
            @Value("${app.auth.password-reset-ttl:1h}") Duration ttl) {
        this.tokens = tokens;
        this.users = users;
        this.mailer = mailer;
        this.activation = activation;
        this.passwordEncoder = passwordEncoder;
        this.limits = limits;
        this.frontendUrl = frontendUrl.replaceAll("/+$", "");
        this.ttl = ttl;
    }

    /**
     * Wysyła link na adres konta (login albo e-mail jak przy logowaniu). Konto bez adresu, zablokowane albo usunięte
     * nic nie dostaje; konto jeszcze nieaktywowane dostaje nowy link aktywacyjny.
     */
    @Transactional
    public void request(String login) {
        Optional<AppUser> found = find(login).filter(user -> user.isEnabled() && user.getDeletedAt() == null
                && user.getEmail() != null && !user.getEmail().isBlank());
        if (found.isEmpty()) {
            log.info("Prośba o nowe hasło dla nieznanego konta albo konta bez adresu e-mail: {}", login);
            return;
        }
        AppUser user = found.get();
        if (!limits.passwordResetMailAllowed(user.getId())) {
            log.warn("Za dużo próśb o nowe hasło dla konta {}, kolejny link nie poszedł", user.getUsername());
            return;
        }
        if (user.isPendingActivation()) {
            activation.sendActivationLink(user);
            return;
        }
        Instant now = Instant.now();
        tokens.closeOpenFor(user.getId(), now);
        String token = newToken();
        PasswordResetToken saved = tokens.save(new PasswordResetToken(user, hash(token), now.plus(ttl)));
        mailer.sendPasswordResetLink(user.getEmail(), user.getDisplayName(), user.getUsername(),
                frontendUrl + "/nowe-haslo?token=" + token, saved.getExpiresAt());
        log.info("Wysłano link do nowego hasła dla konta {}", user.getUsername());
    }

    /** Czy link jeszcze działa (strona nowego hasła pokazuje od razu, że wygasł, zamiast po wpisaniu hasła). */
    @Transactional(readOnly = true)
    public PasswordResetCheckResponse check(String token) {
        AppUser user = usable(token).getUser();
        return new PasswordResetCheckResponse(user.getUsername(), user.getDisplayName());
    }

    /** Ustawia nowe hasło z linku: wylogowuje konto wszędzie, zamyka link i linki aktywacyjne. */
    @Transactional
    public void reset(String token, String newPassword) {
        PasswordResetToken reset = usable(token);
        AppUser user = reset.getUser();
        Instant now = Instant.now();
        user.changePassword(passwordEncoder.encode(newPassword));
        reset.markUsed(now);
        tokens.closeOpenFor(user.getId(), now);
        activation.revokeLinks(user);
        log.info("Nowe hasło z linku dla konta {}", user.getUsername());
    }

    private PasswordResetToken usable(String token) {
        Instant now = Instant.now();
        return Optional.ofNullable(token).filter(value -> !value.isBlank())
                .flatMap(value -> tokens.findByTokenHash(hash(value)))
                .filter(found -> found.isUsable(now))
                .filter(found -> found.getUser().isEnabled() && found.getUser().getDeletedAt() == null)
                .orElseThrow(() -> ApiException.badRequest(INVALID_MESSAGE));
    }

    private Optional<AppUser> find(String login) {
        String value = login == null ? "" : login.trim();
        if (value.isEmpty()) {
            return Optional.empty();
        }
        Optional<AppUser> byUsername = users.findWithRoleByUsername(AppUser.normalizeUsername(value));
        if (byUsername.isPresent() || !value.contains("@")) {
            return byUsername;
        }
        List<AppUser> byEmail = users.findWithRoleByEmail(AppUser.normalizeEmail(value));
        return byEmail.size() == 1 ? Optional.of(byEmail.getFirst()) : Optional.empty();
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
