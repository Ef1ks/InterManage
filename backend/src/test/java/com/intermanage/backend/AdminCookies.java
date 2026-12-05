package com.intermanage.backend;

import java.time.Duration;
import java.time.Instant;

import org.springframework.security.oauth2.jwt.Jwt;

import com.intermanage.backend.auth.security.AdminSession;
import com.intermanage.backend.auth.security.BackgroundAccounts;
import com.intermanage.backend.auth.security.JwtService;

import jakarta.servlet.http.Cookie;

/**
 * Sesja panelu administratora dla testów, bez przechodzenia kodu z aplikacji (to sprawdza
 * {@code AdminPanelIntegrationTests}). Konta firmy ({@code /api/settings/users}) przyjmują tylko sesję panelu.
 */
final class AdminCookies {

    private AdminCookies() {
    }

    /** Ciasteczko panelu dla właściciela zalogowanego ciasteczkiem sklepu. */
    static Cookie of(Cookie shopCookie, JwtService jwtService, BackgroundAccounts accounts) {
        Jwt shop = jwtService.decode(shopCookie.getValue(), JwtService.Use.WEB).orElseThrow();
        var principal = accounts.principalOf(shop).orElseThrow();
        Jwt admin = jwtService.issue(principal, JwtService.Use.ADMIN, Instant.now(), Duration.ofMinutes(30));
        return new Cookie(AdminSession.COOKIE, admin.getTokenValue());
    }
}
