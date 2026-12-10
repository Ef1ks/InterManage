package com.intermanage.backend.promotion.component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Ceny promocji z plików .PRO (Opracowanie gazetki, Ustaw promocje) do Mercalys, składane przez serwer, żeby dało się je
 * zlecić na komputerze sklepu: te same polecenia co {@code buildProImportMacro} w {@code mercalys-macro.ts}; zmiana
 * ekranów Mercalys = zmiana w obu miejscach.
 *
 * <p>Dla każdego pliku nagłówek operacji jak przy wprowadzaniu promocji (kod taryfy, nazwa, typ 1, początek i koniec z
 * okresu pliku; początek przed dziś = dziś), Wpisz, Import i wybór pliku w oknie Windows, zamknięcie raportu PDF. Gdy
 * Mercalys zgłosi artykuły z błędem: Zamknij, Błąd, podwójny klik w błąd „już w promocji z identyczną datą początku”,
 * na panelu ar-e077 „zastosuj nową promocję do wszystkich artykułów w innej promocji z tą samą datą”, Zatwierdź (i Tak,
 * jeśli zapyta); potem podwójny klik w błąd „marża ujemna”, na panelu ar-e078 wiersz „wszystkie ujemne marże”,
 * Zatwierdź, Tak; z pustą listą Powrót do artykułów. Na końcu Powrót do nagłówka i kolejny
 * plik, a po ostatnim Mercalys na pasek zadań. Każdy plik to krok ({@code #STEP}), więc nieudane makro wznawia się od
 * pliku, na którym stanęło (operacja z tym kodem zakłada się od nowa).
 */
public final class ProImportMacro {

    private static final String WINDOW = "Mercalys";
    private static final String DIALOG = "Les Mousquetaires";
    private static final int PAGE_TIMEOUT_MS = 30000;
    private static final int AFTER_CONFIRM = 1500;

    private static final String IMPORT_BUTTON = "btnB5_Import_LnkBouton";
    /** Okno komunikatu bez tytułu strony: „… — okno dialogowe strony sieci Web”. */
    private static final String ALERT_WINDOW = "okno dialogowe strony";
    /** „Niektóre przesłane artykuły sa w stanie błędu. Pamiętaj przeprowadzic ich kontrolę.” */
    private static final String ERRORS_TEXT = "w stanie b";
    private static final String ALERT_CLOSE = "Fermer";
    private static final String ERRORS_BUTTON = "btnB8_Anomalie_LnkBouton";
    private static final String ERRORS_SCREEN = "btnB2_TraiterAnomalie_LnkBouton";
    private static final String NEGATIVE_MARGIN_TEXT = "ujemn";
    private static final String FIX_SCREEN = "txnZ11_MargeAAtteindre_TxtBox";
    private static final String INTEGRATE_ALL_TEXT = "wszystkie ujemne";
    private static final String FIX_APPROVE = "btnB2_Valider_LnkBouton";
    private static final String FIX_TEXT = "Poprawi";
    /** Błąd „Już w promocji z identyczną datą początku”. */
    private static final String SAME_START_TEXT = "identyczn";
    /** Wiersz panelu ar-e077: zastosuj nową promocję do wszystkich artykułów z inną promocją o tej samej dacie początku. */
    private static final String APPLY_ALL_TEXT =
            "Zastosować nową promo dla wszystkich artykułów będących już w innej promo z tą samą datą początku";
    private static final String BACK_BUTTON = "btnB1_Retour_LnkBouton";
    private static final String CODE_FIELD = "lstZ1_CodeOp_TxtBox";

    private static final int FILE_DIALOG = 30000;
    private static final int PDF = 180000;
    private static final int ERRORS_ALERT = 3000;
    private static final int ERROR_ROW = 3000;
    private static final int FIX_ROUNDS = 3;
    private static final int AFTER_PICK = 500;
    /** Na pytanie „Tak / Nie” po zatwierdzeniu błędu daty początku, jeśli Mercalys o nie zapyta. */
    private static final int SAME_START_QUESTION = 5000;
    private static final int BEFORE_BACK = 500;
    private static final int NAME_LIMIT = 30;

    /** Plik cen promocji: kod operacji (kod taryfy), nazwa, okres i pełna ścieżka pliku na dysku sklepu. */
    public record File(String code, String name, LocalDate dateFrom, LocalDate dateTo, String path) {
    }

    private ProImportMacro() {
    }

    public static String build(List<File> files, LocalDate today) {
        List<String> out = new ArrayList<>();
        out.add("# Ceny promocji z plików: " + files.size());
        out.add(ReportSaveMacro.OPEN_LINE);
        for (int index = 0; index < files.size(); index++) {
            file(out, files.get(index), index + 1, files.size(), today);
        }
        out.add(MacroSteps.END);
        out.add("WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
    }

    private static void file(List<String> out, File file, int n, int count, LocalDate today) {
        String fixed = "PRO_FIXED_" + n;
        String done = "PRO_DONE_" + n;
        String name = file.name().length() > NAME_LIMIT ? file.name().substring(0, NAME_LIMIT) : file.name();
        out.add(MacroSteps.step("plik " + file.path() + ", kod " + file.code()));
        out.add("# Plik " + n + "/" + count + ": " + file.path() + ", kod " + file.code() + ", " + file.dateFrom()
                + " - " + file.dateTo());
        LocalDate start = file.dateFrom().isBefore(today) ? today : file.dateFrom();
        PromoEntryMacro.header(out, file.code(), name, start, file.dateTo(), "_" + n);
        out.add("WEBWAIT|" + WINDOW + "|" + IMPORT_BUTTON + "||" + PAGE_TIMEOUT_MS);
        out.add("WEBCLICK|" + WINDOW + "|" + IMPORT_BUTTON);
        out.add("FILEOPEN|" + file.path() + "|" + FILE_DIALOG);
        out.add("PDFCLOSE|" + PDF);
        // Bez komunikatu o błędach od razu Powrót do nagłówka.
        out.add("IFDIALOG|" + ALERT_WINDOW + "|" + ERRORS_TEXT + "|" + ALERT_CLOSE + "|" + done + "|" + ERRORS_ALERT);
        out.add("SLEEP|" + AFTER_CONFIRM);
        out.add("WEBWAIT|" + WINDOW + "|" + ERRORS_BUTTON + "||" + PAGE_TIMEOUT_MS);
        out.add("WEBCLICK|" + WINDOW + "|" + ERRORS_BUTTON);
        out.add("WEBWAIT|" + WINDOW + "|" + ERRORS_SCREEN + "||" + PAGE_TIMEOUT_MS);
        for (int round = 1; round <= FIX_ROUNDS; round++) {
            String margin = "PRO_MARGIN_" + n + "_" + round;
            String noQuestion = "PRO_SAME_OK_" + n + "_" + round;
            out.add("# Błąd „już w promocji z identyczną datą początku”, podejście " + round);
            out.add("WEBIFDBLROW|" + WINDOW + "|*|" + SAME_START_TEXT + "|" + margin + "|" + ERROR_ROW);
            out.add("WEBWAIT|" + WINDOW + "|" + FIX_APPROVE + "||" + PAGE_TIMEOUT_MS);
            out.add("WEBTEXTCLICK|" + WINDOW + "|" + APPLY_ALL_TEXT + "|" + PAGE_TIMEOUT_MS);
            out.add("SLEEP|" + AFTER_PICK);
            out.add("WEBCLICK|" + WINDOW + "|" + FIX_APPROVE);
            out.add("WEBIFSEEN|" + DIALOG + "|Oui|" + noQuestion + "|" + SAME_START_QUESTION);
            out.add("WEBCLICK|" + DIALOG + "|Oui");
            out.add("LABEL|" + noQuestion);
            out.add("SLEEP|" + AFTER_CONFIRM);
            out.add("WEBWAIT|" + WINDOW + "|" + ERRORS_SCREEN + "||" + PAGE_TIMEOUT_MS);
            out.add("LABEL|" + margin);
            out.add("# Błąd „marża ujemna”, podejście " + round);
            out.add("WEBIFDBLROW|" + WINDOW + "|*|" + NEGATIVE_MARGIN_TEXT + "|" + fixed + "|" + ERROR_ROW);
            out.add("WEBWAIT|" + WINDOW + "|" + FIX_SCREEN + "||" + PAGE_TIMEOUT_MS);
            out.add("WEBTEXTCLICK|" + WINDOW + "|" + INTEGRATE_ALL_TEXT + "|" + PAGE_TIMEOUT_MS);
            out.add("SLEEP|" + AFTER_PICK);
            out.add("WEBCLICK|" + WINDOW + "|" + FIX_APPROVE);
            out.add("WEBWAIT|" + DIALOG + "|Oui|" + FIX_TEXT + "|" + PAGE_TIMEOUT_MS);
            out.add("WEBCLICK|" + DIALOG + "|Oui");
            out.add("SLEEP|" + AFTER_CONFIRM);
            out.add("WEBWAIT|" + WINDOW + "|" + ERRORS_SCREEN + "||" + PAGE_TIMEOUT_MS);
        }
        out.add("LABEL|" + fixed);
        // Lista błędów → artykuły operacji.
        out.add("SLEEP|" + BEFORE_BACK);
        out.add("WEBCLICK|" + WINDOW + "|" + BACK_BUTTON);
        out.add("LABEL|" + done);
        // Artykuły operacji → nagłówek.
        out.add("WEBWAIT|" + WINDOW + "|" + IMPORT_BUTTON + "||" + PAGE_TIMEOUT_MS);
        out.add("SLEEP|" + BEFORE_BACK);
        out.add("WEBCLICK|" + WINDOW + "|" + BACK_BUTTON);
        out.add("WEBWAIT|" + WINDOW + "|" + CODE_FIELD + "||" + PAGE_TIMEOUT_MS);
    }
}
