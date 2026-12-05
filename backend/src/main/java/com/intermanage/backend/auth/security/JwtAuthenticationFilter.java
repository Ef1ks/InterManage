package com.intermanage.backend.auth.security;

import java.util.ArrayList;
import java.util.List;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Uwierzytelnia żądanie na podstawie JWT z ciasteczka {@value JwtService#COOKIE_NAME} albo, w aplikacji mobilnej,
 * z nagłówka {@code Authorization: Bearer} (odnowiony token wraca wtedy w {@value JwtService#REFRESHED_TOKEN_HEADER}). Przy każdym żądaniu wczytuje
 * użytkownika z bazy, żeby zmiany wprowadzone przez właściciela (uprawnienia roli, zmiana roli, blokada konta,
 * reset hasła) działały od razu, bez ponownego logowania. Nieważny lub wygasły token, zablokowane konto albo inna
 * wersja sesji niż w tokenie zostawiają żądanie nieuwierzytelnione (chronione endpointy zwrócą 401).
 * Ważny, ale starszy token jest wymieniany na nowy ({@link JwtService#refreshIfDue}), więc aktywny użytkownik
 * nie zostaje wylogowany w trakcie pracy; razem z nim odnawiają się konta zalogowane w tle ({@link BackgroundAccounts}).
 * Konto otwarte przed godziną blokady po pracy ({@link WorkdayLock}) albo bez żądań dłużej niż blokada po bezczynności
 * ({@link IdleLock}) trafia do tła i wraca dopiero po PIN-ie, o ile jego właściciel tego nie wyłączył ({@link AutoLogout}).
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String LOGOUT_PATH = "/api/auth/logout";
    private static final String ADMIN_LOGOUT_PATH = "/api/admin/auth/logout";
    /**
     * Strumień wiadomości na żywo ({@code GET /api/stores/{id}/live}): przeglądarka łączy się sama, także bez ruchu
     * użytkownika, więc ten żądanie nie odnawia tokenu (inaczej blokada po bezczynności i po pracy nigdy by nie nadeszła).
     */
    private static final Pattern LIVE_PATH = Pattern.compile("^/api/stores/[^/]+/live$");
    /** Sklep z adresu: uprawnienia konta to jego ranga w tym sklepie. */
    private static final Pattern STORE_PATH = Pattern.compile("^/api/stores/([0-9a-fA-F-]{36})(?:/.*)?$");

    private final JwtService jwtService;
    private final BackgroundAccounts backgroundAccounts;
    private final WorkdayLock workdayLock;
    private final IdleLock idleLock;
    private final AutoLogout autoLogout;
    private final AdminSession adminSession;
    private final SecurityContextHolderStrategy contextHolder = SecurityContextHolder.getContextHolderStrategy();

    public JwtAuthenticationFilter(JwtService jwtService, BackgroundAccounts backgroundAccounts,
            WorkdayLock workdayLock, IdleLock idleLock, AutoLogout autoLogout, AdminSession adminSession) {
        this.jwtService = jwtService;
        this.backgroundAccounts = backgroundAccounts;
        this.workdayLock = workdayLock;
        this.idleLock = idleLock;
        this.autoLogout = autoLogout;
        this.adminSession = adminSession;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // Aplikacja mobilna wysyła token w nagłówku; z nagłówkiem ciasteczko się nie liczy. Z nagłówka przechodzi tylko
        // token mobilny, a z ciasteczka tylko token przeglądarki (token konta w tle nie loguje żadnego żądania).
        String bearer = JwtService.bearerToken(request);
        boolean logout = LOGOUT_PATH.equals(request.getRequestURI());
        boolean live = LIVE_PATH.matcher(request.getRequestURI()).matches();
        UUID storeId = storeOf(request.getRequestURI());
        if (authenticateAdmin(request, response, storeId)) {
            chain.doFilter(request, response);
            return;
        }
        jwtService.decodeActive(request).ifPresent(jwt -> backgroundAccounts.principalOf(jwt).map(found -> found.forStore(storeId))
                .ifPresent(principal -> {
            Instant now = Instant.now();
            boolean workdayDue = workdayLock.due(jwt, now);
            boolean renewed = false;
            if (bearer == null && !logout && (workdayDue || idleLock.mayBeDue(jwt, now))) {
                AutoLogout.Rules rules = autoLogout.rules(principal.getId());
                if ((workdayDue && rules.workday()) || idleLock.due(jwt, rules.idle(), now)) {
                    // Po pracy albo po bezczynności: konto idzie do tła, żądanie zostaje bez logowania (401, strona logowania z PIN-em).
                    backgroundAccounts.moveToBackground(request, response, principal, JwtService.rememberMe(jwt));
                    return;
                }
                // Konto bez blokady po pracy: nowy token, żeby nie sprawdzać ustawień przy każdym żądaniu.
                // Strumień na żywo tokenu nie wymienia (zrobi to najbliższe zwykłe żądanie).
                if (workdayDue && !live) {
                    jwtService.writeTokenCookie(response, principal, JwtService.rememberMe(jwt));
                    renewed = true;
                }
            }
            SecurityContext context = contextHolder.createEmptyContext();
            context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                    principal, null, principal.getAuthorities()));
            contextHolder.setContext(context);
            // Przy wylogowaniu nie odnawiamy, bo nowe ciasteczko przykryłoby to czyszczące.
            if (!logout && !live
                    && (renewed || jwtService.refreshIfDue(response, jwt, principal, bearer != null))
                    && bearer == null) {
                backgroundAccounts.refresh(request, response, principal.getId());
            }
        }));
        chain.doFilter(request, response);
    }

    /**
     * Panel administratora: sesja z ciasteczka {@link AdminSession#COOKIE} (tylko na adresie panelu) daje właścicielowi
     * jego uprawnienia i {@link AdminSession#AUTHORITY}. Konto, które przestało być właścicielem, traci panel od razu.
     */
    private boolean authenticateAdmin(HttpServletRequest request, HttpServletResponse response, UUID storeId) {
        Jwt jwt = adminSession.active(request).orElse(null);
        if (jwt == null) {
            return false;
        }
        AppUserPrincipal principal = backgroundAccounts.principalOf(jwt).filter(AppUserPrincipal::isOwner)
                .map(found -> found.forStore(storeId)).orElse(null);
        if (principal == null) {
            return false;
        }
        List<GrantedAuthority> authorities = new ArrayList<>(principal.getAuthorities());
        authorities.add(new SimpleGrantedAuthority(AdminSession.AUTHORITY));
        SecurityContext context = contextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities));
        contextHolder.setContext(context);
        if (!ADMIN_LOGOUT_PATH.equals(request.getRequestURI()) && !LIVE_PATH.matcher(request.getRequestURI()).matches()) {
            adminSession.refreshIfDue(response, jwt, principal);
        }
        return true;
    }

    static UUID storeOf(String path) {
        Matcher matcher = path == null ? null : STORE_PATH.matcher(path);
        if (matcher == null || !matcher.matches()) {
            return null;
        }
        try {
            return UUID.fromString(matcher.group(1));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
