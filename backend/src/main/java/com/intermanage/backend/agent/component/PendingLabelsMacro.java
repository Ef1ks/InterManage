package com.intermanage.backend.agent.component;

import java.util.List;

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

    private PendingLabelsMacro() {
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
