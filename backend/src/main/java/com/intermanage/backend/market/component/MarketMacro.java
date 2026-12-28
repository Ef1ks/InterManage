package com.intermanage.backend.market.component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.market.entity.MarketReport;

/**
 * Makro z raportami programu kasowego Market 3.0 (polecenia {@code MARKET…} RetiloDo): po zalogowaniu jedna linia
 * {@code MARKETREPORT} na raport i dzień, zawsze jeden dzień (zakres Market sumuje w jedną tabelę albo się wywala).
 * Błąd jednego dnia nie zatrzymuje następnych, zgłasza go {@code MARKETEND}. Linia {@value #OPEN_LINE} w bazie jest bez
 * hasła; dokłada je serwer przy starcie makra. Pliki wysyła agent z folderu {@value #FOLDER} (tylko ten zna).
 */
public final class MarketMacro {

    public static final String PLAYER_VERSION = "1.49";
    public static final int PLAYER_MAJOR = 1;
    public static final int PLAYER_MINOR = 49;
    public static final String AGENT_VERSION = "1.22.0";
    public static final int AGENT_MAJOR = 1;
    public static final int AGENT_MINOR = 22;

    static final String OPEN_LINE = "MARKETOPEN";
    static final String FOLDER = "C:\\Users\\Public\\Documents\\Retilo\\Market\\";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final Pattern REPORT_LINE = Pattern.compile("(?m)^MARKETREPORT\\|(\\d+)\\|[^|]+\\|([^|\\r\\n]+)\\r?$");
    private static final Pattern FILE_KEY = Pattern.compile("(\\d{3})-(\\d{4}-\\d{2}-\\d{2})");
    private static final Pattern EMPTY = Pattern.compile("(\\d{3}-\\d{4}-\\d{2}-\\d{2})=EMPTY");

    /** Raport za jeden dzień; {@link #key()} („521-2026-12-22”) łączy linię makra, plik i wynik. */
    public record Item(MarketReport report, LocalDate day) {

        public String key() {
            return report.number() + "-" + day;
        }

        String path() {
            return FOLDER + key() + "." + report.extension();
        }
    }

    private MarketMacro() {
    }

    public static String build(List<Item> items) {
        List<String> lines = new ArrayList<>();
        lines.add("# Raporty z programu Market");
        lines.add(OPEN_LINE);
        for (Item item : items) {
            lines.add("MARKETREPORT|" + item.report().number() + "|" + DATE.format(item.day()) + "|" + item.path());
        }
        lines.add("WINMIN|Market 3.0 ahk_exe Forcom.Market.exe");
        lines.add("MARKETEND");
        return String.join("\r\n", lines) + "\r\n";
    }

    /** Makro z logowaniem, tylko do wysłania na komputer. */
    public static String signIn(String macro, String login, String password) {
        return macro.replace("\r\n" + OPEN_LINE + "\r\n",
                "\r\n" + OPEN_LINE + "|" + login + "|" + password + "\r\n");
    }

    public static List<AgentMacroApi.Upload> files(String macro) {
        return REPORT_LINE.matcher(macro).results().map(match -> {
            String path = match.group(2);
            String name = path.substring(path.lastIndexOf('\\') + 1);
            return new AgentMacroApi.Upload(name.substring(0, name.lastIndexOf('.')), path);
        }).toList();
    }

    /** Klucz pliku; {@code null}, gdy to nie raport z Marketu. */
    public static Item parse(String key) {
        Matcher match = FILE_KEY.matcher(key == null ? "" : key.strip());
        if (!match.matches()) {
            return null;
        }
        try {
            LocalDate day = LocalDate.parse(match.group(2));
            return Arrays.stream(MarketReport.values()).filter(report -> report.number().equals(match.group(1)))
                    .findFirst().map(report -> new Item(report, day)).orElse(null);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** Wynik makra: dni, za które Market nie ma danych (zapis jak z odtwarzacza). */
    public static List<String> emptyKeys(List<String> codes) {
        return codes == null ? List.of()
                : codes.stream().filter(code -> code != null && EMPTY.matcher(code.strip()).matches())
                        .map(String::strip).toList();
    }

    /** Dni bez danych z zapisanego wyniku makra. */
    public static List<Item> emptyItems(List<String> codes) {
        return emptyKeys(codes).stream().map(code -> parse(code.substring(0, code.indexOf('=')))).toList();
    }
}
