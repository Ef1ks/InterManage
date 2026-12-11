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
import java.util.OptionalLong;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.admin.component.LoginLog;
import com.intermanage.backend.admin.entity.LoginResult;
import com.intermanage.backend.auth.dto.TotpSetupResponse;
import com.intermanage.backend.auth.dto.TwoFactorChallengeResponse;
import com.intermanage.backend.auth.dto.TwoFactorStatusResponse;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.entity.TwoFactorChallenge;
import com.intermanage.backend.auth.entity.TwoFactorMethod;
import com.intermanage.backend.auth.entity.TwoFactorPurpose;
import com.intermanage.backend.auth.entity.UserTwoFactor;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.repository.TwoFactorChallengeRepository;
import com.intermanage.backend.auth.repository.UserTwoFactorRepository;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.auth.security.RateLimitFilter;
import com.intermanage.backend.auth.security.RequestLimits;
import com.intermanage.backend.common.component.QrSvg;
import com.intermanage.backend.common.component.SecretCipher;
import com.intermanage.backend.common.component.Totp;
import com.intermanage.backend.common.exception.ApiException;

/**
 * Weryfikacja dwuetapowa kont: włączanie w Moim koncie (aplikacja uwierzytelniająca albo kod na e-mail, potwierdzone
 * pierwszym poprawnym kodem) i drugi krok logowania po poprawnym haśle (przeglądarka, dodanie konta przy
 * przełączaniu, aplikacja mobilna). Przejście na konto zalogowane już w tle PIN-em nie pyta o kod, bo konto przeszło
 * go przy dodaniu.
 */
@Service
public class TwoFactorService {

    static final String ISSUER = "retilo";
    private static final Logger log = LoggerFactory.getLogger(TwoFactorService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration CHALLENGE_TTL = Duration.ofMinutes(10);
    private static final Duration RESEND_GAP = Duration.ofSeconds(30);
    private static final String EXPIRED_MESSAGE = "Logowanie wygasło. Podaj login i hasło jeszcze raz.";

    private final UserTwoFactorRepository factors;
    private final TwoFactorChallengeRepository challenges;
    private final AppUserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final SecretCipher cipher;
    private final AccountMailer mailer;
    private final RequestLimits limits;
    private final LoginLog loginLog;

    public TwoFactorService(UserTwoFactorRepository factors, TwoFactorChallengeRepository challenges,
            AppUserRepository users, PasswordEncoder passwordEncoder, SecretCipher cipher, AccountMailer mailer,
            RequestLimits limits, LoginLog loginLog) {
        this.factors = factors;
        this.challenges = challenges;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.cipher = cipher;
        this.mailer = mailer;
        this.limits = limits;
        this.loginLog = loginLog;
    }

    /** Konto po drugim kroku logowania i jego „Nie wylogowuj mnie” z pierwszego kroku. */
    public record Completed(AppUserPrincipal principal, boolean rememberMe) {
    }

    // ---- Moje konto ----

    @Transactional(readOnly = true)
    public TwoFactorStatusResponse status(UUID userId) {
        AppUser user = load(userId);
        return factors.findActive(userId)
                .map(active -> new TwoFactorStatusResponse(active.getMethod(), active.getConfirmedAt(), user.getEmail()))
                .orElseGet(() -> new TwoFactorStatusResponse(null, null, user.getEmail()));
    }

    /** Nowy sekret aplikacji (kod QR); obowiązuje dopiero po potwierdzeniu kodem z aplikacji. */
    @Transactional
    public TotpSetupResponse startTotp(UUID userId, String currentPassword) {
        AppUser user = checkPassword(userId, currentPassword);
        Instant now = Instant.now();
        factors.findPending(userId, TwoFactorMethod.TOTP).forEach(pending -> pending.revoke(now));
        String secret = Totp.newSecret();
        factors.save(new UserTwoFactor(userId, TwoFactorMethod.TOTP, cipher.encrypt(secret)));
        String uri = Totp.uri(ISSUER, user.getUsername(), secret);
        return new TotpSetupResponse(secret, uri, QrSvg.of(uri), user.getUsername());
    }

    @Transactional
    public TwoFactorStatusResponse confirmTotp(UUID userId, String code) {
        UserTwoFactor pending = factors.findPending(userId, TwoFactorMethod.TOTP).stream().findFirst()
                .orElseThrow(() -> ApiException.conflict("Najpierw zeskanuj kod QR w aplikacji."));
        Instant now = Instant.now();
        OptionalLong step = Totp.verify(cipher.decrypt(pending.getSecretEncrypted()), code, now, pending.getLastStep());
        if (step.isEmpty()) {
            throw ApiException.badRequest("Nieprawidłowy kod. Wpisz kod, który teraz pokazuje aplikacja.");
        }
        pending.usedStep(step.getAsLong());
        enable(userId, pending, now);
        log.info("Weryfikacja dwuetapowa aplikacją włączona dla konta {}", userId);
        return status(userId);
    }

    /** Kod na adres konta: dopiero jego wpisanie włącza kody na e-mail (adres musi działać). */
    @Transactional
    public void startEmail(UUID userId, String currentPassword) {
        AppUser user = checkPassword(userId, currentPassword);
        if (user.getEmail() == null || user.getEmail().isBlank()) {
            throw ApiException.conflict("Konto nie ma adresu e-mail. Poproś przełożonego o jego dodanie.");
        }
        Instant now = Instant.now();
        challenges.findOpen(userId, TwoFactorPurpose.SETUP_EMAIL).forEach(open -> open.complete(now));
        TwoFactorChallenge challenge = challenges.save(new TwoFactorChallenge(userId, TwoFactorPurpose.SETUP_EMAIL,
                TwoFactorMethod.EMAIL, null, false, now.plus(CHALLENGE_TTL)));
        sendCode(user, challenge, now, true);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public TwoFactorStatusResponse confirmEmail(UUID userId, String code) {
        Instant now = Instant.now();
        TwoFactorChallenge challenge = challenges.findOpen(userId, TwoFactorPurpose.SETUP_EMAIL).stream()
                .filter(open -> open.isOpen(now)).findFirst()
                .orElseThrow(() -> ApiException.conflict("Kod wygasł. Wyślij nowy."));
        if (!codeMatches(challenge, code)) {
            challenge.failed();
            throw ApiException.badRequest("Nieprawidłowy kod. Wpisz kod z ostatniego maila.");
        }
        challenge.complete(now);
        enable(userId, factors.save(new UserTwoFactor(userId, TwoFactorMethod.EMAIL, null)), now);
        log.info("Weryfikacja dwuetapowa kodem na e-mail włączona dla konta {}", userId);
        return status(userId);
    }

    @Transactional
    public TwoFactorStatusResponse disable(UUID userId, String currentPassword) {
        checkPassword(userId, currentPassword);
        revokeAll(userId);
        log.info("Weryfikacja dwuetapowa wyłączona przez właściciela konta {}", userId);
        return status(userId);
    }

    /** Zgubiony telefon: właściciel aplikacji wyłącza weryfikację konta w panelu administratora. */
    @Transactional
    public void disableByAdmin(UUID userId, UUID adminId) {
        load(userId);
        revokeAll(userId);
        log.info("Weryfikacja dwuetapowa konta {} wyłączona przez administratora {}", userId, adminId);
    }

    @Transactional(readOnly = true)
    public Optional<TwoFactorMethod> activeMethod(UUID userId) {
        return factors.findActive(userId).map(UserTwoFactor::getMethod);
    }

    private void enable(UUID userId, UserTwoFactor enabled, Instant now) {
        factors.findOpen(userId).stream().filter(open -> !open.getId().equals(enabled.getId()))
                .forEach(open -> open.revoke(now));
        // Znacznik poprzedniej metody musi trafić do bazy przed potwierdzeniem nowej (jedna obowiązująca na konto).
        factors.flush();
        enabled.confirm(now);
    }

    private void revokeAll(UUID userId) {
        Instant now = Instant.now();
        factors.findOpen(userId).forEach(open -> open.revoke(now));
    }

    // ---- Logowanie ----

    /**
     * Po poprawnym haśle: krok z kodem, gdy konto ma weryfikację (przy kodach na e-mail kod od razu idzie mailem),
     * albo pusty, gdy nie ma i można zalogować.
     */
    @Transactional
    public Optional<TwoFactorChallengeResponse> challengeFor(AppUserPrincipal principal, TwoFactorPurpose purpose,
            boolean rememberMe) {
        Optional<UserTwoFactor> active = factors.findActive(principal.getId());
        if (active.isEmpty()) {
            return Optional.empty();
        }
        TwoFactorMethod method = active.get().getMethod();
        Instant now = Instant.now();
        String token = newToken();
        TwoFactorChallenge challenge = challenges.save(new TwoFactorChallenge(principal.getId(), purpose, method,
                hash(token), rememberMe, now.plus(CHALLENGE_TTL)));
        AppUser user = load(principal.getId());
        if (method == TwoFactorMethod.EMAIL) {
            if (user.getEmail() == null || user.getEmail().isBlank()) {
                throw ApiException.conflict("Konto ma kody logowania na e-mail, ale nie ma adresu. "
                        + "Poproś właściciela aplikacji o wyłączenie weryfikacji.");
            }
            sendCode(user, challenge, now, false);
        }
        return Optional.of(response(token, challenge, user));
    }

    /** „Wyślij kod ponownie” (kody na e-mail): nowy kod, poprzedni przestaje działać. */
    @Transactional
    public TwoFactorChallengeResponse resend(String token) {
        Instant now = Instant.now();
        TwoFactorChallenge challenge = open(token, now);
        if (challenge.getMethod() != TwoFactorMethod.EMAIL) {
            throw ApiException.conflict("Kod pokazuje aplikacja uwierzytelniająca na telefonie.");
        }
        Instant sent = challenge.getExpiresAt().minus(CHALLENGE_TTL);
        if (now.isBefore(sent.plus(RESEND_GAP))) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Kod właśnie poszedł. Poczekaj chwilę na maila.");
        }
        AppUser user = load(challenge.getUserId());
        sendCode(user, challenge, now, false);
        return response(token, challenge, user);
    }

    /** Sprawdza kod drugiego kroku. Błędne kody liczą się do kroku i do konta, więc zostają mimo błędu. */
    @Transactional(noRollbackFor = ApiException.class)
    public Completed verify(String token, String code, TwoFactorPurpose purpose) {
        Instant now = Instant.now();
        TwoFactorChallenge challenge = open(token, now);
        if (challenge.getPurpose() != purpose) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, EXPIRED_MESSAGE);
        }
        AppUser user = load(challenge.getUserId());
        Duration blocked = limits.twoFactorBlocked(user.getId());
        if (!blocked.isZero()) {
            loginLog.record(user.getUsername(), user.getId(), LoginResult.CODE_BLOCKED);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Za dużo błędnych kodów. Spróbuj ponownie za " + RateLimitFilter.seconds(blocked) + ".");
        }
        if (!matches(challenge, code, now)) {
            challenge.failed();
            limits.twoFactorFailed(user.getId());
            loginLog.record(user.getUsername(), user.getId(), LoginResult.BAD_CODE);
            String message = challenge.getAttempts() >= TwoFactorChallenge.MAX_ATTEMPTS
                    ? "Za dużo błędnych kodów. Podaj login i hasło jeszcze raz."
                    : challenge.getMethod() == TwoFactorMethod.EMAIL
                            ? "Nieprawidłowy kod. Wpisz kod z ostatniego maila."
                            : "Nieprawidłowy kod. Wpisz kod, który teraz pokazuje aplikacja.";
            throw new ApiException(HttpStatus.UNAUTHORIZED, message);
        }
        challenge.complete(now);
        limits.twoFactorSucceeded(user.getId());
        if (!user.isEnabled() || user.getDeletedAt() != null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Nieprawidłowy login lub hasło");
        }
        AppUserPrincipal principal = AppUserPrincipal.from(user);
        principal.eraseCredentials();
        if (!principal.hasStoreAccess()) {
            throw new ApiException(HttpStatus.FORBIDDEN, AuthService.NO_STORE_MESSAGE);
        }
        loginLog.record(user.getUsername(), user.getId(), LoginResult.SUCCESS);
        return new Completed(principal, challenge.isRememberMe());
    }

    private boolean matches(TwoFactorChallenge challenge, String code, Instant now) {
        if (challenge.getMethod() == TwoFactorMethod.EMAIL) {
            return codeMatches(challenge, code);
        }
        // Weryfikacja wyłączona albo zmieniona po haśle: kod ze starej aplikacji nie zadziała.
        Optional<UserTwoFactor> active = factors.findActive(challenge.getUserId())
                .filter(found -> found.getMethod() == TwoFactorMethod.TOTP);
        if (active.isEmpty()) {
            return false;
        }
        OptionalLong step = Totp.verify(cipher.decrypt(active.get().getSecretEncrypted()), code, now,
                active.get().getLastStep());
        step.ifPresent(active.get()::usedStep);
        return step.isPresent();
    }

    private TwoFactorChallenge open(String token, Instant now) {
        return Optional.ofNullable(token).filter(value -> !value.isBlank())
                .flatMap(value -> challenges.findByTokenHash(hash(value)))
                .filter(found -> found.isOpen(now))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, EXPIRED_MESSAGE));
    }

    private void sendCode(AppUser user, TwoFactorChallenge challenge, Instant now, boolean setup) {
        if (!limits.twoFactorMailAllowed(user.getId())) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Za dużo kodów wysłanych na e-mail. Spróbuj ponownie za kilkanaście minut.");
        }
        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        Instant expiresAt = now.plus(CHALLENGE_TTL);
        challenge.newCode(codeHash(challenge.getId(), code), expiresAt);
        mailer.sendTwoFactorCode(user.getEmail(), user.getDisplayName(), code, setup, expiresAt);
    }

    private static boolean codeMatches(TwoFactorChallenge challenge, String code) {
        String digits = code == null ? "" : code.replaceAll("\\s", "");
        if (challenge.getCodeHash() == null || !digits.matches("\\d{6}")) {
            return false;
        }
        return MessageDigest.isEqual(challenge.getCodeHash().getBytes(StandardCharsets.US_ASCII),
                codeHash(challenge.getId(), digits).getBytes(StandardCharsets.US_ASCII));
    }

    private static TwoFactorChallengeResponse response(String token, TwoFactorChallenge challenge, AppUser user) {
        String destination = challenge.getMethod() == TwoFactorMethod.EMAIL ? maskEmail(user.getEmail()) : null;
        return new TwoFactorChallengeResponse(true, token, challenge.getMethod(), destination,
                challenge.getExpiresAt());
    }

    /** {@code jan.kowalski@firma.pl} → {@code j…i@firma.pl}: pracownik rozpozna adres, obcy go nie pozna. */
    static String maskEmail(String email) {
        if (email == null) {
            return null;
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return "…";
        }
        String local = email.substring(0, at);
        String masked = local.length() <= 2 ? local.charAt(0) + "…" : local.charAt(0) + "…" + local.charAt(local.length() - 1);
        return masked + email.substring(at);
    }

    private AppUser checkPassword(UUID userId, String currentPassword) {
        AppUser user = load(userId);
        if (currentPassword == null || user.getPasswordHash() == null
                || !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw ApiException.badRequest("Obecne hasło jest nieprawidłowe");
        }
        return user;
    }

    private AppUser load(UUID userId) {
        return users.findWithRoleById(userId).orElseThrow(() -> ApiException.notFound("Nie znaleziono użytkownika"));
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String codeHash(UUID challengeId, String code) {
        return hash(challengeId + ":" + code);
    }

    private static String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
