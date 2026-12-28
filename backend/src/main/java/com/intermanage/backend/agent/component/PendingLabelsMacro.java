package com.intermanage.backend.agent.component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;

import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Makro co godzinę: oczekujące etykiety w Mercalys (Artykuł → Etykietki → Oczekuje), potem wysłanie cen na kasy
 * (Sprzed. → Połączenie z kasami → Wysyłanie do Kas → Zatwierdź). Etykiety robi polecenie odtwarzacza
 * {@code WEBLABELS}: najpierw „WG ITM8” każdy format z listy od najniższego, z datą wydruku od równą dacie „Etykiety
 * w oczekiwaniu od”, format z więcej niż {@value #MAX_PAGES} stronami czeka; potem takie formaty „WG NOMENKLATURY”,
 * rejon od 0 do {@value #ENDS} (koniec:procent zmniejszenia zakresu, gdy stron jest za dużo; bez procentu połowa). PDF
 * każdego wydruku zamyka i potwierdza „Drukowanie przebiegło prawidłowo?”. Wysyłkę robi {@code WEBTILLS}; „Żaden plik
 * nie został wysłany na kasy” to też koniec bez błędu. Gdy operację przetwarza inny użytkownik Mercalys, oba polecenia
 * czekają minutę i próbują ponownie, najwyżej 15 razy (AutoJob od {@value #PLAYER_VERSION}).
 */
public final class PendingLabelsMacro {

    public static final String TITLE = "Oczekujące etykiety i ceny na kasy";
    /** WEBLABELS z ponawianiem przy blokadzie i WEBTILLS. */
    public static final String PLAYER_VERSION = "1.01";
    public static final int PLAYER_MAJOR = 1;
    public static final int PLAYER_MINOR = 1;
    static final int MAX_PAGES = 40;
    static final String ENDS = "10,46,99:25";
    /** Duży wydruk etykiet Mercalys przygotowuje do kilkunastu minut. */
    static final int PDF_TIMEOUT_MS = 900000;
    /** Wysyłanie do kas po Zatwierdź. */
    static final int TILLS_TIMEOUT_MS = 900000;

    private static final String WINDOW = "Mercalys";
    private static final String DIALOG = "Les Mousquetaires";

    /**
     * Wysłanie cen na kasy (Sprzed. → Połączenie z kasami → Wysyłanie do Kas → Zatwierdź) na końcu makr, które
     * zmieniają ceny w Mercalys (zmiana cen z pliku, cena zwykła, przecena), żeby kasy miały nową cenę od razu, a nie
     * dopiero po makrze oczekujących etykiet. Wymaga odtwarzacza od {@value #PLAYER_VERSION}.
     */
    public static final String TILLS_LINE = "WEBTILLS|Mercalys|SEND|" + TILLS_TIMEOUT_MS;

    /** Wydruk oczekujących etykiet, też na końcu makr, po których Mercalys dodaje artykuły do oczekujących. */
    public static final String LABELS_LINE = "WEBLABELS|" + WINDOW + "|" + DIALOG + "|" + MAX_PAGES + "|PRINT|" + ENDS
            + "|" + PDF_TIMEOUT_MS;

    private static final String NOMENCLATURE = "#NOMENKLATURA|";

    private PendingLabelsMacro() {
    }

    public static boolean hasLabels(String macro) {
        return macro.contains("WEBLABELS|");
    }

    /**
     * Makro z etykietami i dopisaną na końcu linią {@code #NOMENKLATURA|010101-06,010201-14,…}: prawdziwe podrodziny
     * sklepu, żeby RetiloDo (od 1.46) dzieliło za duży rejon na istniejących rodzinach i podrodzinach, a nie liczbę 99
     * na pół. Dla starszych wersji to komentarz. {@code codes}: kody nomenklatury; liczą się 6-cyfrowe.
     */
    public static String withNomenclature(String macro, Collection<String> codes) {
        List<String> ranges = new ArrayList<>();
        String first = null;
        String last = null;
        for (String code : new TreeSet<>(codes)) {
            if (code.length() != 6) {
                continue;
            }
            boolean next = last != null && code.startsWith(last.substring(0, 4))
                    && Integer.parseInt(code) == Integer.parseInt(last) + 1;
            if (!next) {
                addRange(ranges, first, last);
                first = code;
            }
            last = code;
        }
        addRange(ranges, first, last);
        if (ranges.isEmpty()) {
            return macro;
        }
        return macro + (macro.endsWith("\n") ? "" : "\r\n") + NOMENCLATURE + String.join(",", ranges) + "\r\n";
    }

    private static void addRange(List<String> ranges, String first, String last) {
        if (first != null) {
            ranges.add(first.equals(last) ? first : first + "-" + last.substring(4));
        }
    }

    public static String build() {
        return String.join("\r\n", List.of(
                "# " + TITLE,
                ReportSaveMacro.OPEN_LINE,
                LABELS_LINE,
                TILLS_LINE,
                "WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW)) + "\r\n";
    }
}
