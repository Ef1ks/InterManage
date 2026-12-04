package com.intermanage.backend.agent.component;

import java.util.List;

import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Makro czyszczące oczekujące etykiety w Mercalys (Artykuł → Etykietki → Oczekuje). Całą pętlę robi polecenie
 * odtwarzacza {@code WEBLABELS} (AutoJob od 0.{@value #PLAYER_MINOR}): najpierw „WG ITM8” każdy format z listy od
 * najniższego, z datą wydruku od równą dacie „Etykiety w oczekiwaniu od”, format z więcej niż {@value #MAX_PAGES}
 * stronami czeka; potem takie formaty „WG NOMENKLATURY”, rejon od 0 do {@value #ENDS} (koniec:procent zmniejszenia
 * zakresu, gdy stron jest za dużo; bez procentu połowa). PDF każdego wydruku zamyka i potwierdza „Drukowanie
 * przebiegło prawidłowo?”.
 */
public final class PendingLabelsMacro {

    /** Polecenie WEBLABELS. */
    public static final int PLAYER_MINOR = 95;
    static final int MAX_PAGES = 40;
    static final String ENDS = "10,46,99:25";
    /** Duży wydruk etykiet Mercalys przygotowuje do kilkunastu minut. */
    static final int PDF_TIMEOUT_MS = 900000;

    private static final String WINDOW = "Mercalys";
    private static final String DIALOG = "Les Mousquetaires";

    private PendingLabelsMacro() {
    }

    public static String build() {
        return String.join("\r\n", List.of(
                "# Oczekujące etykiety",
                ReportSaveMacro.OPEN_LINE,
                "WEBLABELS|" + WINDOW + "|" + DIALOG + "|" + MAX_PAGES + "|PRINT|" + ENDS + "|" + PDF_TIMEOUT_MS,
                "WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW)) + "\r\n";
    }
}
