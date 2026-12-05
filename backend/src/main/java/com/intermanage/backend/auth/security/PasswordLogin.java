package com.intermanage.backend.auth.security;

import java.time.Duration;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.intermanage.backend.admin.component.LoginLog;
import com.intermanage.backend.admin.entity.LoginResult;
import com.intermanage.backend.auth.service.AuthService;
import com.intermanage.backend.common.exception.ApiException;

/** Sprawdza login i hasło (logowanie w przeglądarce, w aplikacji mobilnej i dodanie konta przy przełączaniu). */
@Component
public class PasswordLogin {

    private final AuthenticationManager authenticationManager;
    private final RequestLimits limits;
    private final LoginLog loginLog;

    public PasswordLogin(AuthenticationManager authenticationManager, RequestLimits limits, LoginLog loginLog) {
        this.authenticationManager = authenticationManager;
        this.limits = limits;
        this.loginLog = loginLog;
    }

    public AppUserPrincipal authenticate(String username, String password) {
        // Po serii błędów login czeka (także z dobrym hasłem) na adresie, z którego padły, a po dużo dłuższej
        // serii (zgadywanie z wielu adresów) na każdym.
        String ip = clientAddress();
        Duration blocked = limits.loginBlocked(username, ip);
        if (!blocked.isZero()) {
            loginLog.record(username, null, LoginResult.BLOCKED);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Za dużo nieudanych logowań na to konto. "
                    + "Spróbuj ponownie za " + RateLimitFilter.seconds(blocked) + ".");
        }
        AppUserPrincipal principal;
        try {
            principal = (AppUserPrincipal) authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(username, password))
                    .getPrincipal();
        } catch (AuthenticationException e) {
            limits.loginFailed(username, ip);
            loginLog.record(username, null, LoginResult.BAD_CREDENTIALS);
            // Jeden komunikat dla złego loginu, hasła i zablokowanego konta - nie zdradzamy, które konta istnieją.
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Nieprawidłowy login lub hasło");
        }
        limits.loginSucceeded(username, ip);
        // Sprawdzane dopiero po poprawnym haśle, żeby komunikat nie zdradzał, które konta istnieją.
        if (!principal.hasStoreAccess()) {
            loginLog.record(username, principal.getId(), LoginResult.NO_STORE);
            throw new ApiException(HttpStatus.FORBIDDEN, AuthService.NO_STORE_MESSAGE);
        }
        loginLog.record(username, principal.getId(), LoginResult.SUCCESS);
        return principal;
    }

    /** Adres klienta bieżącego żądania (za nginx z {@code X-Forwarded-For}, jak w limitach zapytań). */
    private static String clientAddress() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest().getRemoteAddr() : "";
    }
}
