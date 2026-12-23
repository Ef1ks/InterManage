package com.intermanage.backend.portal.component;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import com.intermanage.backend.produceorder.component.DeliveryDays;
import com.intermanage.backend.common.component.ReportText;

/**
 * Odczyt stron WWW portalu Grupy Muszkieterów (HTML, bez JavaScriptu; układ z nagrań z 10.12.2026):
 * <ul>
 * <li>pliki raportów sklepu: {@code ?launch_macro=download-file&idpage=5656&file=<base64 ścieżki>}, ścieżka np.
 * {@code data/raporty/wykazincydentow/10023_261209_261209_W_NS_INCYDENTY.xlsx},</li>
 * <li>pliki na stronie gazetki: {@code ?launch_macro=html-download-file&file=<base64 numeru>} z nazwą pliku w treści
 * linku (np. „UTRZYMYWANIE CEN Gazetka nr 50_2026 … - aktualizacja 10.12.2026.xlsx”),</li>
 * <li>lista zamówień warzyw IMC w SOWA (21.12.2026): wiersz z numerem, tytułem, dostawami, terminem i linkiem do
 * PDF-a {@code go.live.php?launch_modul=sowa&launch_modul_macro=imc-pdf&id=4040},</li>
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
    private static final Pattern PRODUCE_PDF = Pattern.compile("launch_modul_macro=imc-pdf&id=(\\d{1,9})\\b");
    private static final Pattern PRODUCE_PAGE = Pattern.compile("/imc/-/(\\d{1,3})/");
    private static final Pattern STRONG = Pattern.compile("(?is)<strong[^>]*>(.*?)</strong>");
    private static final Pattern VALID = Pattern.compile("(?i)OBOWI\\S*\\s+(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})\\s*[-–]\\s*"
            + "(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})");
    private static final Pattern ROW_DATE = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})(?: (\\d{2}:\\d{2}:\\d{2}))?");
    private static final int MAX_PROMO_DAYS = 60;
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

    /**
     * Formularz z listy IMC, PDF pod {@code url}: gazetka ({@code promotional}) albo stała oferta tygodniowa.
     * {@code dispatches} to rozrzuty, czyli dni wysyłki; towar jest w sklepie następnego dnia.
     */
    public record ProduceForm(int number, String title, boolean promotional, LocalDate validFrom, LocalDate validTo,
            LocalDateTime orderUntil, List<LocalDate> dispatches, String url) {
    }

    /** SOWA ma własne logowanie, już po zalogowaniu do portalu. */
    public boolean sowaLoggedOut(String html) {
        return html.contains("class=\"sowa_login\"");
    }

    /** Czy to w ogóle lista zamówień IMC (pusta lista ma sam formularz wyszukiwania). */
    public boolean produceList(String html) {
        return html.contains("sa_status") || html.contains("imc-pdf");
    }

    /**
     * Formularze z listy IMC. Gazetka ma w tytule daty „(OBOWIĄZUJE 05.01.2027 - 13.01.2027)”. Stałe zamówienia tygodniowe
     * (sałaty, zioła, kiełki, kwiaty) dat nie mają: ich tydzień liczy się od pierwszej dostawy.
     */
    public List<ProduceForm> produceForms(String html) {
        List<ProduceForm> forms = new ArrayList<>();
        for (String row : html.split("(?i)<tr(?=[\\s>])")) {
            Matcher number = PRODUCE_PDF.matcher(HtmlUtils.htmlUnescape(row));
            Matcher strong = STRONG.matcher(row);
            if (!number.find() || !strong.find()) {
                continue;
            }
            String title = text(strong.group(1));
            LocalDateTime until = null;
            TreeSet<LocalDate> dispatches = new TreeSet<>();
            try {
                Matcher date = ROW_DATE.matcher(text("<tr" + row));
                while (date.find()) {
                    LocalDate day = LocalDate.parse(date.group(1));
                    if (date.group(2) == null) {
                        dispatches.add(day);
                    } else {
                        until = day.atTime(LocalTime.parse(date.group(2)));
                    }
                }
            } catch (DateTimeException e) {
                // Data, której nie ma w kalendarzu: formularz bez pewnych dni nie może zmieniać zamówień.
                continue;
            }
            LocalDate from = null;
            LocalDate to = null;
            Matcher valid = VALID.matcher(title);
            if (valid.find()) {
                try {
                    from = date(valid, 1);
                    to = date(valid, 4);
                } catch (DateTimeException e) {
                    from = null;
                }
            }
            // Dłuższa niż dwa miesiące „gazetka” to literówka w dacie, która zawyżałaby zamówienia tygodniami.
            boolean promotional = from != null && !to.isBefore(from) && !to.isAfter(from.plusDays(MAX_PROMO_DAYS));
            if (!promotional) {
                if (dispatches.isEmpty()) {
                    continue;
                }
                from = DeliveryDays.ofDispatch(dispatches.first());
                LocalDate week = from.plusDays(6);
                LocalDate untilNext = DeliveryDays.nextAfter(DeliveryDays.ofDispatch(dispatches.last())).minusDays(1);
                to = untilNext.isAfter(week) ? untilNext : week;
            }
            int id = Integer.parseInt(number.group(1));
            forms.add(new ProduceForm(id, title, promotional, from, to, until, List.copyOf(dispatches),
                    BASE + "go.live.php?launch_modul=sowa&launch_modul_macro=imc-pdf&id=" + id));
        }
        return forms;
    }

    private static LocalDate date(Matcher matcher, int group) {
        return LocalDate.of(Integer.parseInt(matcher.group(group + 2)), Integer.parseInt(matcher.group(group + 1)),
                Integer.parseInt(matcher.group(group)));
    }

    /**
     * Następna strona listy IMC (link „następna »”, strony od 0) albo {@code null}. Adres składamy sami: przeglądarka
     * zapisuje linki pełne, a portal może oddać względne.
     */
    public String nextProducePage(String html, int current) {
        Matcher page = PRODUCE_PAGE.matcher(html);
        while (page.find()) {
            if (Integer.parseInt(page.group(1)) == current + 1) {
                return BASE + "go.live.php/PL-H3408/imc/-/" + (current + 1) + "/";
            }
        }
        return null;
    }

    /** Numer strony listy IMC z jej adresu; pierwsza ma 0. */
    public static int producePageNumber(String url) {
        Matcher page = PRODUCE_PAGE.matcher(url);
        return page.find() ? Integer.parseInt(page.group(1)) : 0;
    }

    private static String text(String html) {
        return HtmlUtils.htmlUnescape(TAG.matcher(html).replaceAll(" ")).replace('\u00a0', ' ')
                .replaceAll("\\s+", " ").strip();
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
        if (value.startsWith("PL-H") || value.startsWith("go.live.php") || value.startsWith("?")) {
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
