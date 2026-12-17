package com.intermanage.backend.basedelivery.component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Makro kodów MEA składane przez serwer (agent sklepu wykonuje tylko makra z serwera): te same polecenia co
 * {@code buildMeaMacro} w {@code mercalys-macro.ts}; zmiana ekranów Mercalys = zmiana w obu miejscach.
 *
 * <p>Dla każdego kodu filtr Nazwa Cad. w Liście Cadencier (ca-e064) i po kolei każdy plik z kodem: Przetworzenie,
 * Wybór, Zatwierdź, Integracja, Integracja, Tak, zamknięcie PDF-a, Powrót. Zintegrowany plik znika z listy, więc makro
 * bierze zawsze pierwszy widoczny, aż lista jest pusta. Wymaga odtwarzacza od 0.41.
 */
public final class MeaCodeMacro {

    private static final String WINDOW = "Mercalys";
    private static final String PROGRAM_WINDOW = ReportSaveMacro.PROGRAM_WINDOW;
    private static final String DIALOG = "Les Mousquetaires";
    private static final String PDF_WINDOW = "ahk_class AcrobatSDIWindow";
    private static final String GRID = "dgDetail";
    /** Rano Mercalys potrafi ładować jeden ekran kilka minut (jak {@code MEA_PAGE_TIMEOUT_MS} we froncie). */
    private static final int PAGE_TIMEOUT_MS = 300000;
    /** Integracja dużego pliku (jak {@code INTEGRATION_TIMEOUT_MS} we froncie). */
    private static final int INTEGRATION_TIMEOUT_MS = 900000;
    private static final int LATE_PDF_MS = 8000;
    private static final int FILTER_CHECK_MS = 300;
    /** Pod jednym kodem bywa 1-3 plików cadencier; tyle razy makro bierze najwyżej pierwszy plik z listy. */
    static final int MAX_FILES = 5;

    private static final String CADENCIER_TAB = "mnTp_CADENCIER";
    private static final String LIST_MENU_ITEM = "mnTv_CADENCIER_ca-e064_ListeCadenciers";
    private static final String NAME_FILTER = "txtZ1_LibelleCadencier_TxtBox";
    private static final String ROW_BUTTON = "ibtC11_Traitement";
    /** „Wybór”; obok jest „Wybór wysz.” ({@code btnB11_SelectionRecherche}): nie ten. */
    private static final String SELECTION = "btnB3_Select_LnkBouton";
    private static final String APPROVE_SELECTION = "btnB2_Valider_LnkBouton";
    private static final String INTEGRATION = "btnB8_Integration_LnkBouton";
    private static final String INTEGRATE = "btnB2_Integrer_LnkBouton";
    private static final String INTEGRATE_TEXT = "integracj";
    private static final String BACK = "btnB1_Retour_LnkBouton";

    /** Kod trafia do linii makra i do wyrażenia regularnego, więc tylko litery i cyfry. */
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9]{1,20}");
    private static final String STEP_PREFIX = "kod MEA ";
    /** Linia podsumowania odtwarzacza po ostatnim pliku kodu. */
    private static final Pattern FILES = Pattern.compile("(?m)^\\s*(\\w+): obsłużone pliki: (\\d+)");

    private MeaCodeMacro() {
    }

    public static boolean isCode(String code) {
        return code != null && CODE.matcher(code).matches();
    }

    /** Kody makra w kolejności kroków (z linii {@code #STEP|kod MEA …}, więc także w makrze wznowionym). */
    public static List<String> codes(String macro) {
        return MacroSteps.names(macro).stream().filter(name -> name.startsWith(STEP_PREFIX))
                .map(name -> name.substring(STEP_PREFIX.length()).strip()).filter(MeaCodeMacro::isCode).toList();
    }

    /**
     * Kody, które makro na pewno wpisało (jak {@code meaResult} w {@code mea-result.ts}). Podsumowanie odtwarzacza ma
     * „52817: obsłużone pliki: 2” po ostatnim pliku kodu: 0 = kod bez pliku do przetworzenia, nie wpisany. Udane makro:
     * kod bez linii też jest wpisany (koniec na limicie plików albo za długie podsumowanie). Przerwane: tylko kody
     * z plikami i kody z kroków skończonych przed błędem ({@code stepsDone}).
     */
    public static List<String> entered(List<String> codes, boolean done, Integer stepsDone, String message) {
        Map<String, Integer> files = new HashMap<>();
        Matcher matcher = FILES.matcher(message == null ? "" : message);
        while (matcher.find()) {
            files.put(matcher.group(1), Integer.parseInt(matcher.group(2)));
        }
        int finished = stepsDone == null ? 0 : Math.min(stepsDone, codes.size());
        List<String> entered = new ArrayList<>();
        for (int i = 0; i < codes.size(); i++) {
            Integer count = files.get(codes.get(i));
            boolean ok = count != null ? count > 0 : done || i < finished;
            if (ok) {
                entered.add(codes.get(i));
            }
        }
        return entered;
    }

    public static String build(List<String> codes) {
        List<String> out = new ArrayList<>();
        out.add("# Kody MEA: " + codes.size());
        out.add(ReportSaveMacro.OPEN_LINE);
        out.add("WEBENSURE|" + WINDOW + "|" + LIST_MENU_ITEM + "|" + CADENCIER_TAB);
        out.add("WEBCLICK|" + WINDOW + "|" + LIST_MENU_ITEM);
        out.add("WEBWAIT|" + WINDOW + "|" + NAME_FILTER + "||" + PAGE_TIMEOUT_MS);
        for (String code : codes) {
            if (!isCode(code)) {
                throw new IllegalArgumentException("Niedozwolony kod MEA: " + code);
            }
            String label = "mea-" + code;
            out.add(MacroSteps.step(STEP_PREFIX + code));
            out.add("# Kod MEA " + code);
            for (int file = 1; file <= MAX_FILES; file++) {
                String typed = label + "-" + file;
                String retyped = typed + "-again";
                // Pole filtra ma inny kod = wpisz; ma ten kod = przeskok za wpisywanie.
                String otherCode = "WEBIFVALUE|" + WINDOW + "|" + NAME_FILTER + "|^(?!" + code + "$)|";
                String typeCode = "WEBKEY|" + WINDOW + "|" + NAME_FILTER + "|^a" + code + "{Enter}";
                out.addAll(List.of(
                        "# Plik " + file,
                        // Raport poprzedniego pliku potrafi otworzyć się dopiero teraz: zamykamy go przed klawiszami.
                        "WINCLOSEALL|" + PDF_WINDOW + "|0",
                        otherCode + typed + "|" + FILTER_CHECK_MS,
                        typeCode,
                        // PDF, który wyskoczył w trakcie wpisywania, zabrał klawisze: zamykamy i wpisujemy jeszcze raz.
                        otherCode + typed + "|" + FILTER_CHECK_MS,
                        "WINCLOSEALL|" + PDF_WINDOW + "|" + LATE_PDF_MS,
                        otherCode + retyped + "|" + FILTER_CHECK_MS,
                        typeCode,
                        "LABEL|" + retyped,
                        "LABEL|" + typed,
                        "WEBIFROW|" + WINDOW + "|" + NAME_FILTER + "|" + GRID + "|" + ROW_BUTTON + "|1|" + code + "|"
                                + label + "|" + PAGE_TIMEOUT_MS,
                        "WEBCLICK|" + WINDOW + "|%ROW%",
                        "WEBWAIT|" + WINDOW + "|" + SELECTION + "||" + PAGE_TIMEOUT_MS,
                        "WEBCLICK|" + WINDOW + "|" + SELECTION,
                        "WEBWAIT|" + WINDOW + "|" + APPROVE_SELECTION + "||" + PAGE_TIMEOUT_MS,
                        "WEBCLICK|" + WINDOW + "|" + APPROVE_SELECTION,
                        "WEBWAIT|" + WINDOW + "|" + INTEGRATION + "||" + PAGE_TIMEOUT_MS,
                        "WEBCLICK|" + WINDOW + "|" + INTEGRATION,
                        "WEBWAIT|" + WINDOW + "|" + INTEGRATE + "||" + PAGE_TIMEOUT_MS,
                        "WEBCLICK|" + WINDOW + "|" + INTEGRATE,
                        "WEBWAIT|" + DIALOG + "|Oui|" + INTEGRATE_TEXT + "|" + PAGE_TIMEOUT_MS,
                        "WEBCLICK|" + DIALOG + "|Oui",
                        // Raport otwiera się po integracji (przy dużym pliku ponad minutę); dopiero potem Powrót.
                        "WINCLOSEALL|" + PDF_WINDOW + "|" + INTEGRATION_TIMEOUT_MS,
                        "WEBWAIT|" + WINDOW + "|" + BACK + "||" + INTEGRATION_TIMEOUT_MS,
                        "WEBCLICK|" + WINDOW + "|" + BACK,
                        "WEBWAIT|" + WINDOW + "|" + NAME_FILTER + "||" + PAGE_TIMEOUT_MS));
            }
            out.add("LABEL|" + label);
        }
        out.add(MacroSteps.END);
        out.add("WINMIN|" + PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
    }
}
