package com.intermanage.backend.auth.security;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;
import org.springframework.web.util.WebUtils;

import com.nimbusds.jose.jwk.source.ImmutableSecret;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Wystawia i weryfikuje JWT (HS256) trzymany w ciasteczku HttpOnly {@value #COOKIE_NAME}.
 * Token niesie id użytkownika ({@code sub}) i wersję sesji ({@value #SESSION_VERSION_CLAIM});
 * zmiana hasła podbija wersję w bazie, więc wcześniej wydane tokeny przestają działać.
 * <p>
 * „Nie wylogowuj mnie” ({@value #REMEMBER_ME_CLAIM}) daje token ważny {@code app.auth.remember-me-ttl} w trwałym
 * ciasteczku; bez tego ciasteczko znika po zamknięciu przeglądarki, a token jest ważny {@code app.auth.token-ttl}.
 * W obu przypadkach token starszy niż {@code app.auth.token-refresh-after} jest przy kolejnym żądaniu wymieniany
 * na nowy, więc wygasa dopiero po tak długiej przerwie w korzystaniu z aplikacji.
 */
@Component
public class JwtService {

    public static final String COOKIE_NAME = "AUTH_TOKEN";
    public static final String SESSION_VERSION_CLAIM = "sv";
    public static final String REMEMBER_ME_CLAIM = "rm";
    /**
     * Kiedy konto stało się aktywne w tej przeglądarce (logowanie, przejście PIN-em), w sekundach epoki. Odnowienie
     * tokenu go nie zmienia, więc {@link WorkdayLock} wie, czy konto otwarto przed godziną blokady.
     */
    public static final String UNLOCKED_AT_CLAIM = "ua";
    /** Do czego token służy ({@link Use}); filtr przyjmuje go tylko tam. */
    public static final String USE_CLAIM = "use";

    /**
     * Przeznaczenie tokenu. Token konta w tle (ciasteczko {@value #ACCOUNTS_COOKIE_NAME}) nie loguje żadnego żądania,
     * tylko pozwala przejść na konto (z PIN-em), a token z ciasteczka nie działa w nagłówku Bearer. Inaczej token
     * skopiowany z ciasteczek wspólnego komputera omijał PIN i blokadę po bezczynności i po pracy.
     */
    public enum Use {
        /** Aktywne konto w przeglądarce, ciasteczko {@value #COOKIE_NAME}. */
        WEB("web"),
        /** Konto zalogowane w tle w przeglądarce, wraca po PIN-ie. */
        BACKGROUND("bg"),
        /** Aplikacja mobilna i kiosk: nagłówek {@code Authorization: Bearer}. */
        MOBILE("mob"),
        /** Panel administratora (admin.intermanage.pl) po haśle i kodzie z aplikacji, własne ciasteczko. */
        ADMIN("adm"),
        /** Panel administratora po samym haśle: pozwala tylko podać kod z aplikacji (albo ją połączyć). */
        ADMIN_PENDING("admp");

        private final String claim;

        Use(String claim) {
            this.claim = claim;
        }

        public String claim() {
            return claim;
        }
    }
    /** Konta w tle zmienione w tym żądaniu (np. przez {@link WorkdayLock}); mają pierwszeństwo przed ciasteczkiem. */
    private static final String ACCOUNTS_ATTRIBUTE = JwtService.class.getName() + ".accounts";
    /** Aplikacja mobilna wysyła token w {@code Authorization: Bearer}, a odnowiony dostaje w tym nagłówku. */
    public static final String REFRESHED_TOKEN_HEADER = "X-Auth-Token";
    public static final String BEARER_PREFIX = "Bearer ";
    /** Konta zalogowane w tle w tej przeglądarce (przełączanie kont): ich tokeny rozdzielone {@value #ACCOUNTS_SEPARATOR}. */
    public static final String ACCOUNTS_COOKIE_NAME = "AUTH_ACCOUNTS";
    private static final String ACCOUNTS_SEPARATOR = "|";
    private static final String ACCOUNTS_SEPARATOR_REGEX = "\\|";

    private static final Logger log = LoggerFactory.getLogger(JwtService.class);
    private static final int MIN_SECRET_BYTES = 32;

    private final JwtEncoder encoder;
    private final JwtDecoder decoder;
    private final Duration tokenTtl;
    private final Duration rememberMeTtl;
    private final Duration refreshAfter;
    private final boolean secureCookie;

    public JwtService(@Value("${app.auth.jwt-secret:}") String secret,
            @Value("${app.auth.token-ttl}") Duration tokenTtl,
            @Value("${app.auth.remember-me-ttl}") Duration rememberMeTtl,
            @Value("${app.auth.token-refresh-after}") Duration refreshAfter,
            @Value("${app.auth.cookie-secure}") boolean secureCookie) {
        SecretKey key = secretKey(secret);
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        this.decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        this.tokenTtl = tokenTtl;
        this.rememberMeTtl = rememberMeTtl;
        this.refreshAfter = refreshAfter;
        this.secureCookie = secureCookie;
    }

    public JwtDecoder decoder() {
        return decoder;
    }

    /** Konto staje się aktywne teraz (logowanie, przejście na nie, zmiana hasła). */
    public void writeTokenCookie(HttpServletResponse response, AppUserPrincipal principal, boolean rememberMe) {
        writeTokenCookie(response, issue(principal, rememberMe, Instant.now()), rememberMe);
    }

    private void writeTokenCookie(HttpServletResponse response, Jwt token, boolean rememberMe) {
        // Bez „nie wylogowuj mnie” ciasteczko sesyjne (bez Max-Age) znika po zamknięciu przeglądarki.
        response.addHeader(HttpHeaders.SET_COOKIE,
                cookie(token.getTokenValue(), rememberMe ? rememberMeTtl : Duration.ofSeconds(-1)).toString());
    }

    /** Token bez ciasteczka (aplikacja mobilna trzyma go sama i wysyła w {@code Authorization: Bearer}). */
    public String issueToken(AppUserPrincipal principal, boolean rememberMe) {
        return issue(principal, rememberMe, Instant.now(), Instant.now(), Use.MOBILE).getTokenValue();
    }

    /** Token konta odkładanego do tła ({@link Use#BACKGROUND}). */
    public Jwt issueBackground(AppUserPrincipal principal, boolean rememberMe) {
        return issue(principal, rememberMe, Instant.now(), Instant.now(), Use.BACKGROUND);
    }

    /** Token aktywnego konta w przeglądarce ({@link Use#WEB}). */
    public Jwt issue(AppUserPrincipal principal, boolean rememberMe) {
        return issue(principal, rememberMe, Instant.now());
    }

    public Jwt issue(AppUserPrincipal principal, boolean rememberMe, Instant unlockedAt) {
        return issue(principal, rememberMe, unlockedAt, Instant.now());
    }

    /** Token przeglądarki wystawiony w podanej chwili (testy blokady po bezczynności). */
    public Jwt issue(AppUserPrincipal principal, boolean rememberMe, Instant unlockedAt, Instant now) {
        return issue(principal, rememberMe, unlockedAt, now, Use.WEB);
    }

    public Jwt issue(AppUserPrincipal principal, boolean rememberMe, Instant unlockedAt, Instant now, Use use) {
        return issue(principal, rememberMe, unlockedAt, now, use, rememberMe ? rememberMeTtl : tokenTtl);
    }

    /** Token o własnej ważności (panel administratora: {@code AdminSession}). */
    public Jwt issue(AppUserPrincipal principal, Use use, Instant unlockedAt, Duration ttl) {
        return issue(principal, false, unlockedAt, Instant.now(), use, ttl);
    }

    private Jwt issue(AppUserPrincipal principal, boolean rememberMe, Instant unlockedAt, Instant now, Use use,
            Duration ttl) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(principal.getId().toString())
                .issuedAt(now)
                .expiresAt(now.plus(ttl))
                .claim(SESSION_VERSION_CLAIM, principal.getSessionVersion())
                .claim(REMEMBER_ME_CLAIM, rememberMe)
                .claim(UNLOCKED_AT_CLAIM, unlockedAt.getEpochSecond())
                .claim(USE_CLAIM, use.claim())
                .build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims));
    }

    /** Kiedy konto otwarto w przeglądarce; token sprzed tego pola ma tylko czas wystawienia. */
    public static Instant unlockedAt(Jwt jwt) {
        Object claim = jwt.getClaims().get(UNLOCKED_AT_CLAIM);
        if (claim instanceof Number seconds) {
            return Instant.ofEpochSecond(seconds.longValue());
        }
        return jwt.getIssuedAt() != null ? jwt.getIssuedAt() : Instant.EPOCH;
    }

    /**
     * Wymienia ważny token na nowy z tym samym „nie wylogowuj mnie”, gdy minęło {@code app.auth.token-refresh-after}.
     * Zwraca, czy wymienił.
     */
    public boolean refreshIfDue(HttpServletResponse response, Jwt jwt, AppUserPrincipal principal, boolean bearer) {
        Instant issuedAt = jwt.getIssuedAt();
        if (issuedAt != null && !issuedAt.plus(refreshAfter).isBefore(Instant.now())) {
            return false;
        }
        Jwt fresh = issue(principal, rememberMe(jwt), unlockedAt(jwt), Instant.now(), bearer ? Use.MOBILE : Use.WEB);
        if (bearer) {
            response.setHeader(REFRESHED_TOKEN_HEADER, fresh.getTokenValue());
        } else {
            writeTokenCookie(response, fresh, rememberMe(jwt));
        }
        return true;
    }

    /** Ważny token o podanym przeznaczeniu; token bez oznaczenia (sprzed jego wprowadzenia) nie przechodzi. */
    public Optional<Jwt> decode(String token, Use use) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            Jwt jwt = decoder.decode(token);
            return use.claim().equals(jwt.getClaimAsString(USE_CLAIM)) ? Optional.of(jwt) : Optional.empty();
        } catch (JwtException e) {
            return Optional.empty();
        }
    }

    /** Token aktywnego konta z żądania: z nagłówka Bearer tylko mobilny, z ciasteczka tylko przeglądarki. */
    public Optional<Jwt> decodeActive(HttpServletRequest request) {
        String bearer = bearerToken(request);
        if (bearer != null) {
            return decode(bearer, Use.MOBILE);
        }
        Cookie cookie = WebUtils.getCookie(request, COOKIE_NAME);
        return decode(cookie == null ? null : cookie.getValue(), Use.WEB);
    }

    /** Tokeny kont zalogowanych w tle z ciasteczka {@value #ACCOUNTS_COOKIE_NAME}, w kolejności zapisu. */
    @SuppressWarnings("unchecked")
    public static List<String> accountTokens(HttpServletRequest request) {
        if (request.getAttribute(ACCOUNTS_ATTRIBUTE) instanceof List<?> changed) {
            return (List<String>) changed;
        }
        Cookie cookie = WebUtils.getCookie(request, ACCOUNTS_COOKIE_NAME);
        if (cookie == null || cookie.getValue().isBlank()) {
            return List.of();
        }
        return Arrays.stream(cookie.getValue().split(ACCOUNTS_SEPARATOR_REGEX)).filter(t -> !t.isBlank()).toList();
    }

    /**
     * Zapisuje konta w tle. Ciasteczko jest trwałe, gdy któreś konto ma „nie wylogowuj mnie” (token i tak wygasa
     * wcześniej, jeśli nie ma), inaczej sesyjne. Pusta lista czyści ciasteczko.
     */
    /**
     * Zapisuje konta w tle i zapamiętuje je w żądaniu, żeby dalsza obsługa tego samego żądania (np. przejście na
     * konto) widziała już nową listę, a nie starą z ciasteczka.
     */
    public void writeAccountsCookie(HttpServletRequest request, HttpServletResponse response, List<Jwt> tokens) {
        request.setAttribute(ACCOUNTS_ATTRIBUTE, tokens.stream().map(Jwt::getTokenValue).toList());
        writeAccountsCookie(response, tokens);
    }

    public void writeAccountsCookie(HttpServletResponse response, List<Jwt> tokens) {
        if (tokens.isEmpty()) {
            clearAccountsCookie(response);
            return;
        }
        boolean persistent = tokens.stream().anyMatch(JwtService::rememberMe);
        String value = String.join(ACCOUNTS_SEPARATOR, tokens.stream().map(Jwt::getTokenValue).toList());
        response.addHeader(HttpHeaders.SET_COOKIE,
                cookie(ACCOUNTS_COOKIE_NAME, value, persistent ? rememberMeTtl : Duration.ofSeconds(-1)).toString());
    }

    public void clearAccountsCookie(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookie(ACCOUNTS_COOKIE_NAME, "", Duration.ZERO).toString());
    }

    /** Token z nagłówka {@code Authorization: Bearer}, pusty bez nagłówka. */
    public static String bearerToken(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        return header.substring(BEARER_PREFIX.length()).trim();
    }

    /** Czy ciasteczko żądania ma „nie wylogowuj mnie”; nowy token po zmianie hasła je zachowuje. */
    public boolean rememberMe(HttpServletRequest request) {
        Cookie cookie = WebUtils.getCookie(request, COOKIE_NAME);
        return decode(cookie == null ? null : cookie.getValue(), Use.WEB).map(JwtService::rememberMe).orElse(false);
    }

    public static boolean rememberMe(Jwt jwt) {
        return Boolean.TRUE.equals(jwt.getClaim(REMEMBER_ME_CLAIM));
    }

    public void clearTokenCookie(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString());
    }

    /** Ważny token o podanym przeznaczeniu z ciasteczka {@code name}. */
    public Optional<Jwt> decodeCookie(HttpServletRequest request, String name, Use use) {
        Cookie cookie = WebUtils.getCookie(request, name);
        return decode(cookie == null ? null : cookie.getValue(), use);
    }

    /**
     * Ciasteczko HttpOnly bez domeny, więc tylko dla adresu, który je ustawił (admin.intermanage.pl nie dostaje
     * ciasteczek sklepu i odwrotnie). Ujemny {@code maxAge} = sesyjne, zero = usunięcie.
     */
    public void writeCookie(HttpServletResponse response, String name, String path, String value, Duration maxAge) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(secureCookie)
                .sameSite("Strict")
                .path(path)
                .maxAge(maxAge)
                .build()
                .toString());
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return cookie(COOKIE_NAME, value, maxAge);
    }

    private ResponseCookie cookie(String name, String value, Duration maxAge) {
        return ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(secureCookie)
                .sameSite("Lax")
                .path("/")
                .maxAge(maxAge)
                .build();
    }

    private static SecretKey secretKey(String secret) {
        byte[] bytes;
        if (secret == null || secret.isBlank()) {
            bytes = new byte[MIN_SECRET_BYTES];
            new SecureRandom().nextBytes(bytes);
            log.warn("Brak JWT_SECRET - klucz wylosowany przy starcie, restart backendu wyloguje wszystkich użytkowników");
        } else {
            bytes = secret.getBytes(StandardCharsets.UTF_8);
            if (bytes.length < MIN_SECRET_BYTES) {
                throw new IllegalStateException("JWT_SECRET musi mieć co najmniej " + MIN_SECRET_BYTES + " bajty");
            }
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }
}
