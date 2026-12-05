package com.intermanage.backend.auth.security;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Sesja panelu administratora (admin.intermanage.pl): osobne ciasteczko {@value #COOKIE}, którego nie ma aplikacja
 * sklepu (ciasteczka są przypisane do adresu, bez domeny), więc zalogowanie w sklepie nie otwiera panelu i odwrotnie.
 * Najpierw hasło daje krótkie ciasteczko {@value #PENDING_COOKIE} (tylko do podania kodu z aplikacji), a dopiero kod
 * daje sesję. Sesja wygasa po {@code app.admin.idle-timeout} bez żądań i najpóźniej {@code app.admin.max-session}
 * od podania kodu, bez „nie wylogowuj mnie”.
 */
@Component
public class AdminSession {

    public static final String COOKIE = "ADMIN_TOKEN";
    public static final String PENDING_COOKIE = "ADMIN_PENDING";
    /** Authority żądania z sesji panelu; zwykłe logowanie właściciela jej nie ma. */
    public static final String AUTHORITY = "ADMIN_PANEL";
    private static final String PENDING_PATH = "/api/admin/auth";
    private static final Duration PENDING_TTL = Duration.ofMinutes(10);
    private static final Duration REFRESH_AFTER = Duration.ofMinutes(1);
    private static final Duration SESSION_COOKIE = Duration.ofSeconds(-1);

    private final JwtService jwtService;
    private final Duration idleTimeout;
    private final Duration maxSession;

    public AdminSession(JwtService jwtService,
            @Value("${app.admin.idle-timeout:PT30M}") Duration idleTimeout,
            @Value("${app.admin.max-session:PT12H}") Duration maxSession) {
        this.jwtService = jwtService;
        this.idleTimeout = idleTimeout;
        this.maxSession = maxSession;
    }

    /** Po poprawnym haśle: można już tylko podać kod (albo połączyć aplikację). */
    public void startPending(HttpServletResponse response, AppUserPrincipal principal) {
        Jwt token = jwtService.issue(principal, JwtService.Use.ADMIN_PENDING, Instant.now(), PENDING_TTL);
        jwtService.writeCookie(response, PENDING_COOKIE, PENDING_PATH, token.getTokenValue(), SESSION_COOKIE);
    }

    public Optional<Jwt> pending(HttpServletRequest request) {
        return jwtService.decodeCookie(request, PENDING_COOKIE, JwtService.Use.ADMIN_PENDING);
    }

    /** Po poprawnym kodzie: sesja panelu, a ciasteczko po haśle znika. */
    public void start(HttpServletResponse response, AppUserPrincipal principal) {
        write(response, principal, Instant.now());
        jwtService.writeCookie(response, PENDING_COOKIE, PENDING_PATH, "", Duration.ZERO);
    }

    /** Ważna sesja panelu, która nie przekroczyła najdłuższego czasu od podania kodu. */
    public Optional<Jwt> active(HttpServletRequest request) {
        return jwtService.decodeCookie(request, COOKIE, JwtService.Use.ADMIN)
                .filter(jwt -> JwtService.unlockedAt(jwt).plus(maxSession).isAfter(Instant.now()));
    }

    /** Odnawia sesję przy pracy w panelu (bez przesuwania najdłuższego czasu). */
    public void refreshIfDue(HttpServletResponse response, Jwt jwt, AppUserPrincipal principal) {
        Instant issuedAt = jwt.getIssuedAt();
        if (issuedAt == null || issuedAt.plus(REFRESH_AFTER).isBefore(Instant.now())) {
            write(response, principal, JwtService.unlockedAt(jwt));
        }
    }

    public void clear(HttpServletResponse response) {
        jwtService.writeCookie(response, COOKIE, "/", "", Duration.ZERO);
        jwtService.writeCookie(response, PENDING_COOKIE, PENDING_PATH, "", Duration.ZERO);
    }

    private void write(HttpServletResponse response, AppUserPrincipal principal, Instant unlockedAt) {
        Duration left = Duration.between(Instant.now(), unlockedAt.plus(maxSession));
        Duration ttl = left.compareTo(idleTimeout) < 0 ? left : idleTimeout;
        Jwt token = jwtService.issue(principal, JwtService.Use.ADMIN, unlockedAt, ttl);
        jwtService.writeCookie(response, COOKIE, "/", token.getTokenValue(), SESSION_COOKIE);
    }
}
