package com.intermanage.backend.admin.component;

import java.io.IOException;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.pattern.PathPattern;

import com.intermanage.backend.admin.entity.RequestLogEntry;
import com.intermanage.backend.auth.security.AppUserPrincipal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Każde żądanie do API w logach panelu administratora: metoda, ścieżka, parametry, status, czas, adres IP, konto, sklep
 * z adresu, przeglądarka, wzorzec ścieżki z kontrolera (do opisu, {@link RequestDescriptions}) i to, kto wywołał
 * żądanie (osoba czy automat, nagłówek {@value #ORIGIN_HEADER} albo stałe źródło endpointu), a przy żądaniach zmieniających dane (nie GET) ich treść, bez sekretów
 * ({@link RequestLogContent}). Stoi w łańcuchu Spring Security przed limitami zapytań, więc widzi też odrzucone
 * limitem (429) i bez logowania (401); osobę bierze z kontekstu po przejściu łańcucha.
 * Pomija udane odczyty samego panelu (ogon logów odświeżany co 2 s zalałby tabelę); odrzucone zostają.
 */
public class RequestLogFilter extends OncePerRequestFilter {

    private static final Pattern STORE_PATH = Pattern.compile("^/api/stores/([0-9a-fA-F-]{36})(?:/.*)?$");

    /** Kto wywołał żądanie w przeglądarce: {@code user} albo {@code auto} (frontend, lib/request-origin.ts). */
    public static final String ORIGIN_HEADER = "X-Request-Origin";

    private final AdminLogBuffer buffer;
    private final RequestLogContent content;
    private final RequestDescriptions descriptions;

    public RequestLogFilter(AdminLogBuffer buffer, RequestLogContent content, RequestDescriptions descriptions) {
        this.buffer = buffer;
        this.content = content;
        this.descriptions = descriptions;
    }

    /** Treść zapisujemy tylko z żądań zmieniających dane. */
    private static boolean changesData(HttpServletRequest request) {
        String method = request.getMethod();
        return !"GET".equals(method) && !"HEAD".equals(method) && !"OPTIONS".equals(method);
    }

    /** Formularz z plikami nie idzie przez bufor: pliki opisuje {@link RequestLogContent} po nazwie i rozmiarze. */
    private static boolean multipart(HttpServletRequest request) {
        String type = request.getContentType();
        return type != null && type.toLowerCase(Locale.ROOT).startsWith("multipart/");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path == null || !path.startsWith("/api/");
    }

    private static boolean panelRead(HttpServletRequest request, int status) {
        String path = request.getRequestURI();
        return status < 400 && "GET".equals(request.getMethod()) && path.startsWith("/api/admin/")
                && !path.startsWith("/api/admin/auth/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long started = System.nanoTime();
        Instant at = Instant.now();
        int status = 500;
        ContentCachingRequestWrapper cached = changesData(request) && !multipart(request)
                ? new ContentCachingRequestWrapper(request, RequestLogContent.CACHE_LIMIT) : null;
        try {
            chain.doFilter(cached != null ? cached : request, response);
            status = response.getStatus();
        } finally {
            record(request, cached, status, at, started);
        }
    }

    private void record(HttpServletRequest request, ContentCachingRequestWrapper cached, int status, Instant at,
            long started) {
        if (panelRead(request, status)) {
            return;
        }
        UUID userId = null;
        String username = null;
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AppUserPrincipal principal) {
            userId = principal.getId();
            username = principal.getUsername();
        }
        int durationMs = (int) Math.min(Integer.MAX_VALUE, (System.nanoTime() - started) / 1_000_000);
        String route = routeOf(request);
        RequestDescriptions.Entry described = descriptions.find(request.getMethod(), route, request.getRequestURI());
        buffer.request(new RequestLogEntry(at, request.getMethod(), request.getRequestURI(), status, durationMs,
                request.getRemoteAddr(), userId, username, storeOf(request.getRequestURI()),
                request.getHeader(HttpHeaders.USER_AGENT), content.query(request), body(request, cached),
                descriptions.origin(described, request.getHeader(ORIGIN_HEADER)), route));
    }

    /** Wzorzec ścieżki z kontrolera, który obsłużył żądanie; {@code null}, gdy nie doszło do kontrolera. */
    private static String routeOf(HttpServletRequest request) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (pattern instanceof PathPattern parsed) {
            return parsed.getPatternString();
        }
        return pattern instanceof String text && text.startsWith("/api/") ? text : null;
    }

    private String body(HttpServletRequest request, ContentCachingRequestWrapper cached) {
        if (cached != null) {
            return content.body(request, cached.getContentAsByteArray());
        }
        return changesData(request) && multipart(request) ? content.body(request, null) : null;
    }

    static UUID storeOf(String path) {
        Matcher matcher = STORE_PATH.matcher(path);
        if (!matcher.matches()) {
            return null;
        }
        try {
            return UUID.fromString(matcher.group(1));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
