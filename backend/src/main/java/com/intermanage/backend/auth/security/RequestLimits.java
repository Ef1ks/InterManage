package com.intermanage.backend.auth.security;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Limity zapytań do API z jednego adresu (za Cloudflare i nginx adres klienta podaje {@code X-Forwarded-For}).
 * Logowanie, PIN i hasło mają ciasny limit, czytniki kart własny, agent sklepu własny na każdy klucz (wiele sklepów
 * może wychodzić przez jeden adres), a reszta API szeroki, bo komputery jednego sklepu
 * wychodzą do internetu z tego samego adresu. Do tego nieudane logowania liczone po loginie: po
 * {@code app.rate-limit.login-failures} w oknie login czeka do końca okna na tym adresie, a po
 * {@code app.rate-limit.login-failures-total} na każdym.
 */
@Component
public class RequestLimits {

    private static final Duration MINUTE = Duration.ofMinutes(1);
    private static final Pattern SWITCH = Pattern.compile("/api/auth/accounts/[^/]+/switch");

    private final boolean enabled;
    private final int authPerMinute;
    private final int timeClockPerMinute;
    private final int apiPerMinute;
    private final int loginFailures;
    private final int loginFailuresTotal;
    private final Duration loginFailureWindow;
    private final RateLimiter limiter;

    @Autowired
    public RequestLimits(@Value("${app.rate-limit.enabled:true}") boolean enabled,
            @Value("${app.rate-limit.auth-per-minute:30}") int authPerMinute,
            @Value("${app.rate-limit.time-clock-per-minute:300}") int timeClockPerMinute,
            @Value("${app.rate-limit.api-per-minute:3000}") int apiPerMinute,
            @Value("${app.rate-limit.login-failures:10}") int loginFailures,
            @Value("${app.rate-limit.login-failures-total:100}") int loginFailuresTotal,
            @Value("${app.rate-limit.login-failure-window:15m}") Duration loginFailureWindow) {
        this(enabled, authPerMinute, timeClockPerMinute, apiPerMinute, loginFailures, loginFailuresTotal,
                loginFailureWindow, Clock.systemUTC());
    }

    public RequestLimits(boolean enabled, int authPerMinute, int timeClockPerMinute, int apiPerMinute, int loginFailures,
            int loginFailuresTotal, Duration loginFailureWindow, Clock clock) {
        this.enabled = enabled;
        this.authPerMinute = authPerMinute;
        this.timeClockPerMinute = timeClockPerMinute;
        this.apiPerMinute = apiPerMinute;
        this.loginFailures = loginFailures;
        this.loginFailuresTotal = loginFailuresTotal;
        this.loginFailureWindow = loginFailureWindow;
        this.limiter = new RateLimiter(clock);
    }

    /** Liczy żądanie API; zwraca czas oczekiwania, gdy adres przekroczył limit swojej reguły. */
    public Duration acquire(HttpServletRequest request) {
        if (!enabled) {
            return Duration.ZERO;
        }
        String path = request.getRequestURI();
        String ip = request.getRemoteAddr();
        if (isAuth(request.getMethod(), path)) {
            return limiter.acquire("auth:" + ip, authPerMinute, MINUTE);
        }
        if (path.startsWith("/api/time-clock/")) {
            return limiter.acquire("clock:" + ip, timeClockPerMinute, MINUTE);
        }
        // Agent sklepu: limit czytników kart na klucz, a na adres szeroki (najpierw, żeby zmyślone klucze go nie omijały).
        if (path.startsWith("/api/store-agent/")) {
            Duration wait = limiter.acquire("agents:" + ip, apiPerMinute, MINUTE);
            return wait.isZero() ? limiter.acquire("agent:" + agentKey(request, ip), timeClockPerMinute, MINUTE) : wait;
        }
        return limiter.acquire("api:" + ip, apiPerMinute, MINUTE);
    }

    /**
     * Ile jeszcze login jest zablokowany po nieudanych logowaniach ({@link Duration#ZERO} = nie jest). Po
     * {@code login-failures} błędach login czeka tylko na adresie, z którego padły, więc obcy nie zablokuje konta
     * pracownikom sklepu; z każdego adresu dopiero po {@code login-failures-total} (zgadywanie z wielu adresów).
     */
    public Duration loginBlocked(String username, String ip) {
        if (!enabled) {
            return Duration.ZERO;
        }
        Duration fromAddress = limiter.check(loginKey(username, ip), loginFailures);
        Duration total = limiter.check(loginKey(username), loginFailuresTotal);
        return fromAddress.compareTo(total) >= 0 ? fromAddress : total;
    }

    public void loginFailed(String username, String ip) {
        if (enabled) {
            limiter.record(loginKey(username, ip), loginFailureWindow);
            limiter.record(loginKey(username), loginFailureWindow);
        }
    }

    public void loginSucceeded(String username, String ip) {
        limiter.reset(loginKey(username, ip));
        limiter.reset(loginKey(username));
    }

    /** Błędne kody z aplikacji w panelu administratora: po tylu w oknie kont czeka (na każdym adresie). */
    static final int ADMIN_CODE_FAILURES = 5;

    /**
     * Ile jeszcze konto czeka po błędnych kodach z aplikacji uwierzytelniającej. Licznik jest osobny od haseł
     * i udane hasło go nie zeruje, inaczej znający hasło zgadywałby kod w kolejnych seriach.
     */
    public Duration adminCodeBlocked(String username) {
        return enabled ? limiter.check(adminCodeKey(username), ADMIN_CODE_FAILURES) : Duration.ZERO;
    }

    public void adminCodeFailed(String username) {
        if (enabled) {
            limiter.record(adminCodeKey(username), loginFailureWindow);
        }
    }

    public void adminCodeSucceeded(String username) {
        limiter.reset(adminCodeKey(username));
    }

    /** Błędne kody weryfikacji dwuetapowej konta: po tylu w oknie konto czeka (na każdym adresie). */
    static final int TWO_FACTOR_FAILURES = 10;

    /**
     * Ile jeszcze konto czeka po błędnych kodach drugiego kroku logowania. Jak przy panelu administratora licznik jest
     * osobny od haseł: znający hasło nie zgadnie kodu w kolejnych seriach prób.
     */
    public Duration twoFactorBlocked(UUID userId) {
        return enabled ? limiter.check("2fa:" + userId, TWO_FACTOR_FAILURES) : Duration.ZERO;
    }

    public void twoFactorFailed(UUID userId) {
        if (enabled) {
            limiter.record("2fa:" + userId, loginFailureWindow);
        }
    }

    public void twoFactorSucceeded(UUID userId) {
        limiter.reset("2fa:" + userId);
    }

    /** Najwyżej 3 linki do nowego hasła na konto w kwadransie, żeby nikt nie zasypał skrzynki pracownika. */
    public boolean passwordResetMailAllowed(UUID userId) {
        return !enabled || limiter.acquire("reset-mail:" + userId, 3, Duration.ofMinutes(15)).isZero();
    }

    /** Najwyżej 5 kodów weryfikacji mailem na konto w kwadransie (logowania, „Wyślij ponownie”, włączanie). */
    public boolean twoFactorMailAllowed(UUID userId) {
        return !enabled || limiter.acquire("2fa-mail:" + userId, 5, Duration.ofMinutes(15)).isZero();
    }

    private static String adminCodeKey(String username) {
        return "admin-code:" + username.trim().toLowerCase(Locale.ROOT);
    }

    public static boolean isAuth(String method, String path) {
        return switch (method) {
            case "POST" -> path.startsWith("/api/admin/auth/") || path.equals("/api/auth/login") || path.equals("/api/auth/mobile/login")
                    || path.startsWith("/api/auth/login/") || path.startsWith("/api/auth/mobile/login/")
                    || path.startsWith("/api/auth/password/reset") || path.startsWith("/api/auth/two-factor/")
                    || path.equals("/api/auth/accounts/two-factor")
                    || path.equals("/api/auth/activate") || path.equals("/api/auth/password/setup")
                    || path.equals("/api/auth/accounts") || path.equals("/api/collector/pair") || SWITCH.matcher(path).matches();
            case "PUT" -> path.equals("/api/auth/pin") || path.equals("/api/auth/pin/required")
                    || path.equals("/api/auth/password");
            default -> false;
        };
    }

    /** Skrót klucza z nagłówka, żeby sam klucz nie leżał w licznikach; bez klucza adres. */
    private static String agentKey(HttpServletRequest request, String ip) {
        String authorization = request.getHeader("Authorization");
        return authorization == null || authorization.isBlank() ? ip
                : UUID.nameUUIDFromBytes(authorization.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static String loginKey(String username) {
        return "login:" + (username == null ? "" : username.trim().toLowerCase(Locale.ROOT));
    }

    private static String loginKey(String username, String ip) {
        return loginKey(username) + "@" + ip;
    }
}
