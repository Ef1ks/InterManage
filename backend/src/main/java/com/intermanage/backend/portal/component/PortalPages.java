package com.intermanage.backend.portal.component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import com.intermanage.backend.common.component.ReportText;

/**
 * Odczyt stron WWW portalu Grupy Muszkieterów (HTML, bez JavaScriptu; układ z nagrań z 10.12.2026):
 * <ul>
 * <li>pliki raportów sklepu: {@code ?launch_macro=download-file&idpage=5656&file=<base64 ścieżki>}, ścieżka np.
 * {@code data/raporty/wykazincydentow/10023_261209_261209_W_NS_INCYDENTY.xlsx},</li>
 * <li>pliki na stronie gazetki: {@code ?launch_macro=html-download-file&file=<base64 numeru>} z nazwą pliku w treści
 * linku (np. „UTRZYMYWANIE CEN Gazetka nr 50_2026 … - aktualizacja 10.12.2026.xlsx”),</li>
 * <li>strony gazetek z menu: link z tekstem „Gazetka 50/2026 Wszystkie sklepy”.</li>
 * </ul>
 * Linki są względne ({@code ?launch_macro=…}); przeglądarka woła je od głównego adresu portalu.
 */
@Component
public class PortalPages {

    public static final String HOST = "www.grupamuszkieterow.pl";
    public static final String BASE = "https://" + HOST + "/";

    private static final Pattern LINK = Pattern.compile("(?is)<a\\s[^>]*href\\s*=\\s*\"([^\"]*)\"[^>]*>(.*?)</a>");
    private static final Pattern REPORT_FILE = Pattern
            .compile("launch_macro=download-file&idpage=(\\d+)&file=([A-Za-z0-9+/=_-]+)");
    private static final Pattern NAMED_FILE = Pattern.compile("launch_macro=html-download-file&file=([A-Za-z0-9+/=_-]+)");
    private static final Pattern LEAFLET = Pattern.compile("(?i)gazetka\\s+(\\d{1,2})\\s*/\\s*(\\d{4})\\s+wszystkie\\s+sklepy");
    private static final Pattern TAG = Pattern.compile("(?s)<[^>]*>");

    /** Plik raportu sklepu: ścieżka na portalu (klucz), nazwa pliku i adres do pobrania. */
    public record ReportFile(String path, String fileName, String url) {
    }

    /** Plik na stronie (gazetki): numer pliku na portalu (klucz), nazwa z linku i adres do pobrania. */
    public record NamedFile(String id, String name, String url) {
    }

    /** Strona gazetki z menu portalu. */
    public record LeafletPage(int number, int year, String url) {
    }

    /** Strona dla niezalogowanego (formularz logowania zamiast treści). */
    public boolean loggedOut(String html) {
        return html.contains("f_usr_login_nick");
    }

    public List<ReportFile> reportFiles(String html) {
        Map<String, ReportFile> files = new LinkedHashMap<>();
        for (Link link : links(html)) {
            Matcher matcher = REPORT_FILE.matcher(link.href());
            if (!matcher.find()) {
                continue;
            }
            String path = decode(matcher.group(2));
            if (path == null || path.isBlank()) {
                continue;
            }
            String fileName = path.substring(path.lastIndexOf('/') + 1);
            files.putIfAbsent(path, new ReportFile(path, fileName, BASE + "?launch_macro=download-file&idpage="
                    + matcher.group(1) + "&file=" + matcher.group(2)));
        }
        return List.copyOf(files.values());
    }

    public List<NamedFile> namedFiles(String html) {
        Map<String, NamedFile> files = new LinkedHashMap<>();
        for (Link link : links(html)) {
            Matcher matcher = NAMED_FILE.matcher(link.href());
            if (!matcher.find()) {
                continue;
            }
            String id = decode(matcher.group(1));
            String name = link.text();
            if (id == null || name.isEmpty() || isButton(name)) {
                continue;
            }
            files.putIfAbsent(id, new NamedFile(id, name,
                    BASE + "?launch_macro=html-download-file&file=" + matcher.group(1)));
        }
        return List.copyOf(files.values());
    }

    public List<LeafletPage> leafletPages(String html) {
        Map<String, LeafletPage> pages = new LinkedHashMap<>();
        for (Link link : links(html)) {
            Matcher matcher = LEAFLET.matcher(link.text());
            if (!matcher.find() || !link.href().contains("PL-H")) {
                continue;
            }
            String url = absolute(link.href());
            if (url == null) {
                continue;
            }
            int number = Integer.parseInt(matcher.group(1));
            int year = Integer.parseInt(matcher.group(2));
            pages.putIfAbsent(year + "/" + number, new LeafletPage(number, year, url));
        }
        return List.copyOf(pages.values());
    }

    /** Adres na portalu (tylko {@link #HOST}, https); inny = {@code null}. */
    public static String absolute(String href) {
        String value = HtmlUtils.htmlUnescape(href.strip());
        if (value.startsWith("https://" + HOST + "/")) {
            return value;
        }
        if (value.startsWith("/")) {
            return "https://" + HOST + value;
        }
        if (value.startsWith("PL-H") || value.startsWith("?")) {
            return BASE + value;
        }
        return null;
    }

    private static boolean isButton(String name) {
        String key = ReportText.normalize(name);
        return key.equals("pobierz") || key.equals("podglad");
    }

    private record Link(String href, String text) {
    }

    private static List<Link> links(String html) {
        List<Link> links = new ArrayList<>();
        Matcher matcher = LINK.matcher(html);
        while (matcher.find()) {
            String href = HtmlUtils.htmlUnescape(matcher.group(1));
            String text = HtmlUtils.htmlUnescape(TAG.matcher(matcher.group(2)).replaceAll(" "))
                    .replace('\u00a0', ' ').replaceAll("\\s+", " ").strip();
            links.add(new Link(href, text));
        }
        return links;
    }

    private static String decode(String base64) {
        try {
            String padded = base64 + "=".repeat((4 - base64.length() % 4) % 4);
            return new String(Base64.getDecoder().decode(padded.replace('-', '+').replace('_', '/')),
                    StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
