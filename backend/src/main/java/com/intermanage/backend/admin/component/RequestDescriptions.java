package com.intermanage.backend.admin.component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import com.intermanage.backend.admin.dto.RequestLogDescription;
import com.intermanage.backend.admin.entity.RequestLogEntry;
import com.intermanage.backend.admin.entity.RequestOrigin;

/**
 * Opisy żądań do API na stronie Żądania w panelu administratora, z pliku {@code admin/request-descriptions.txt}
 * (format w jego nagłówku): obszar i czynność zamiast ścieżki, a przy żądaniach z natury automatycznych (liczniki,
 * programy w sklepie) albo zawsze wywołanych przez osobę też to, kto je wysłał. Każdy endpoint musi mieć opis
 * ({@code RequestDescriptionsIntegrationTests}).
 */
@Component
public class RequestDescriptions {

    static final String RESOURCE = "admin/request-descriptions.txt";
    private static final String STORE_PREFIX = "/api/stores/{storeId}";
    private static final Pattern VARIABLE = Pattern.compile("\\{[^}]*}");

    /** Jeden opis: metoda, wzorzec ścieżki, obszar, czynność i stałe źródło żądania ({@code null} = z nagłówka). */
    public record Entry(String method, String route, String area, String action, RequestOrigin origin) {
    }

    private record Matcher(PathPattern pattern, Entry entry) {
    }

    /** Po metodzie i wzorcu ze zmiennymi bez nazw ({@code GET /api/stores/{}/ksef}). */
    private final Map<String, Entry> byRoute;
    /** Do ścieżek bez wzorca (np. odrzucone przed kontrolerem i wpisy sprzed V268), najdokładniejsze najpierw. */
    private final List<Matcher> matchers;

    public RequestDescriptions() {
        this(read());
    }

    RequestDescriptions(List<Entry> entries) {
        Map<String, Entry> routes = new LinkedHashMap<>();
        List<Matcher> list = new ArrayList<>();
        for (Entry entry : entries) {
            if (routes.putIfAbsent(key(entry.method(), entry.route()), entry) != null) {
                throw new IllegalStateException("Opis żądania podany dwa razy: " + entry.method() + " "
                        + entry.route());
            }
            list.add(new Matcher(PathPatternParser.defaultInstance.parse(entry.route()), entry));
        }
        list.sort(Comparator.comparing(Matcher::pattern, PathPattern.SPECIFICITY_COMPARATOR));
        this.byRoute = Map.copyOf(routes);
        this.matchers = List.copyOf(list);
    }

    public Collection<Entry> entries() {
        return byRoute.values();
    }

    /** Opis po wzorcu z kontrolera ({@code route}) albo, bez niego, po samej ścieżce; {@code null}, gdy nie ma. */
    public Entry find(String method, String route, String path) {
        String verb = "HEAD".equals(method) ? "GET" : method;
        if (route != null) {
            Entry entry = byRoute.get(key(verb, route));
            if (entry != null) {
                return entry;
            }
        }
        if (path == null) {
            return null;
        }
        PathContainer container = PathContainer.parsePath(path);
        for (Matcher matcher : matchers) {
            if (matcher.entry().method().equals(verb) && matcher.pattern().matches(container)) {
                return matcher.entry();
            }
        }
        return null;
    }

    /** Opis wpisu z logów (MapStruct). */
    public RequestLogDescription describe(RequestLogEntry entry) {
        Entry found = find(entry.getMethod(), entry.getRoute(), entry.getPath());
        return found == null ? null : new RequestLogDescription(found.area(), found.action());
    }

    /** Kto wysłał żądanie: stały dla endpointu, a bez niego z nagłówka przeglądarki. */
    public RequestOrigin origin(Entry entry, String header) {
        return entry != null && entry.origin() != null ? entry.origin() : RequestOrigin.fromHeader(header);
    }

    /**
     * Wzorce LIKE ścieżek, których opis zawiera {@code word} (wyszukiwarka na stronie Żądania szuka też w opisach),
     * najwyżej {@code limit}.
     */
    public List<String> pathsDescribedBy(String word, int limit) {
        String needle = word.toLowerCase(Locale.ROOT);
        return byRoute.values().stream()
                .filter(entry -> (entry.area() + " " + entry.action()).toLowerCase(Locale.ROOT).contains(needle))
                .map(entry -> VARIABLE.matcher(entry.route().replace("\\", "\\\\").replace("%", "\\%")
                        .replace("_", "\\_")).replaceAll("%"))
                .distinct()
                .limit(limit)
                .toList();
    }

    static String key(String method, String route) {
        return method + " " + VARIABLE.matcher(route).replaceAll("{}");
    }

    private static List<Entry> read() {
        try (InputStream in = new ClassPathResource(RESOURCE).getInputStream()) {
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("Brak pliku " + RESOURCE, e);
        }
    }

    static List<Entry> parse(String text) {
        List<Entry> entries = new ArrayList<>();
        String area = null;
        String prefix = "";
        String[] lines = text.split("\\R");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("==")) {
                String[] parts = line.substring(2).split("\\|", 2);
                area = parts[0].strip();
                prefix = parts.length > 1 ? expand(parts[1].strip()) : "";
                continue;
            }
            int bar = line.indexOf('|');
            if (area == null || bar < 0) {
                throw new IllegalStateException(RESOURCE + ", wiersz " + (i + 1) + ": brak sekcji albo „|”");
            }
            String[] target = line.substring(0, bar).strip().split("\\s+", 2);
            String action = line.substring(bar + 1).strip();
            RequestOrigin origin = null;
            if (action.endsWith("@auto") || action.endsWith("@user")) {
                origin = action.endsWith("@auto") ? RequestOrigin.AUTO : RequestOrigin.USER;
                action = action.substring(0, action.length() - 5).strip();
            }
            String path = target.length > 1 ? target[1].strip() : "";
            String route = path.startsWith("/api") || path.startsWith("~") ? expand(path) : prefix + path;
            if (route.isEmpty() || action.isEmpty()) {
                throw new IllegalStateException(RESOURCE + ", wiersz " + (i + 1) + ": brak ścieżki albo opisu");
            }
            entries.add(new Entry(target[0].toUpperCase(Locale.ROOT), route, area, action, origin));
        }
        return entries;
    }

    private static String expand(String path) {
        return path.startsWith("~") ? STORE_PREFIX + path.substring(1) : path;
    }
}
