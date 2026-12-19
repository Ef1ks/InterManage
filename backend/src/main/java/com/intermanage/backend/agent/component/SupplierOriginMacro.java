package com.intermanage.backend.agent.component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Pochodzenie dostawcy w Mercalys (Obsługa → Dostawcy, ac-e001, „Pochodz.”): dostawcy bazy (538, 88110) mają 1, a nowe
 * artykuły (CADBEZP) da się na nich wczytać tylko z 2. Makro nowych artykułów zmienia je na 2 i po integracji z powrotem
 * na 1, a {@link #restore} przywraca 1 po makrze, które stanęło. Każda zmiana jest sprawdzana na karcie otwartej od
 * nowa; dostawca, który ma już właściwą wartość, jest tylko sprawdzany. Kroki sprawdzone na Mercalys 19.12.2026.
 */
public final class SupplierOriginMacro {

    /** Dostawcy bazy w kolejności zmian. */
    public static final List<String> BASE_SUPPLIERS = List.of("538", "88110");

    private static final String BASE = "1";
    private static final String ORDINARY = "2";
    private static final String CHANGED_PREFIX = "# Pochodzenie na 2: ";
    private static final Pattern CHANGED_LINE = Pattern.compile("(?m)^" + CHANGED_PREFIX + "(\\d+)\\r?$");

    private static final String WINDOW = "Mercalys";
    private static final String DIALOG = "Les Mousquetaires";
    private static final String TAB = "mnTp_MAINTENANCE";
    private static final String MENU = "mnTv_MAINTENANCE_ac-e001_Fournisseurs";
    private static final String CODE = "lstZ01_Code_TxtBox";
    private static final String ORIGIN = "lstZ02_Origine_TxtBox";
    private static final String NAME = "txtZ03_RaisonSociale1_TxtBox";
    private static final String APPROVE = "btnB9_Valider_LnkBouton";
    private static final int PAGE_TIMEOUT_MS = 60000;
    /** Mercalys po cichu odrzuca klik w menu, gdy jeszcze pracuje: po tym czasie klik jest powtarzany. */
    private static final int MENU_RETRY_MS = 20000;

    private SupplierOriginMacro() {
    }

    /** Dostawca bazy na zwykłego (2), przed wczytaniem nowych artykułów. */
    static List<String> toOrdinary(String supplier) {
        List<String> out = new ArrayList<>();
        out.add(CHANGED_PREFIX + supplier);
        out.addAll(change(supplier, BASE, ORDINARY));
        return out;
    }

    /** Z powrotem na dostawcę bazy (1). */
    static List<String> toBase(String supplier) {
        List<String> out = new ArrayList<>();
        out.add("# Pochodzenie z powrotem na 1: " + supplier);
        out.addAll(change(supplier, ORDINARY, BASE));
        return out;
    }

    /** Samo przywrócenie pochodzenia 1. */
    public static String restore(List<String> suppliers) {
        List<String> out = new ArrayList<>();
        out.add("# Dostawcy bazy z powrotem na Pochodz. 1");
        out.add(ReportSaveMacro.OPEN_LINE);
        suppliers.forEach(supplier -> out.addAll(toBase(supplier)));
        out.add("WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
    }

    /** Dostawcy, których makro zmienia na 2 (puste = żadnego). */
    public static List<String> changed(String macro) {
        return CHANGED_LINE.matcher(macro).results().map(match -> match.group(1)).distinct().toList();
    }

    private static List<String> change(String supplier, String from, String to) {
        String label = "pochodz-" + supplier + "-" + to;
        List<String> out = new ArrayList<>(openCard(supplier, label + "-karta"));
        out.addAll(List.of(
                "WEBIFVALUE|" + WINDOW + "|" + ORIGIN + "|^" + from + "$|" + label + "|2000",
                "WEBKEY|" + WINDOW + "|" + ORIGIN + "|^a" + to + "{Tab}",
                "SLEEP|1500",
                "WEBVALUE|" + WINDOW + "|" + ORIGIN + "|^" + to + "$|5000",
                "WEBCLICK|" + WINDOW + "|" + APPROVE,
                "WEBDIALOG|" + DIALOG + "|Utworzy;zachowa;zapis|Oui|15000",
                "SLEEP|3000"));
        // Zapis liczy się dopiero na karcie wczytanej od nowa.
        out.addAll(openCard(supplier, label + "-kontrola"));
        out.add("LABEL|" + label);
        out.add("WEBVALUE|" + WINDOW + "|" + CODE + "|^0*" + supplier + "$|5000");
        out.add("WEBVALUE|" + WINDOW + "|" + ORIGIN + "|^" + to + "$|5000");
        return out;
    }

    /** Świeża karta (kod 0 albo pusty), kod z Tabem i wczytany dostawca. */
    private static List<String> openCard(String supplier, String label) {
        return List.of(
                "WEBENSURE|" + WINDOW + "|" + MENU + "|" + TAB,
                "WEBCLICK|" + WINDOW + "|" + MENU,
                "SLEEP|2000",
                "WEBIFVALUE|" + WINDOW + "|" + CODE + "|^0?$|" + label + "-ponow|" + MENU_RETRY_MS,
                "WEBGOTO|" + label,
                "LABEL|" + label + "-ponow",
                "WEBCLICK|" + WINDOW + "|" + MENU,
                "SLEEP|2000",
                "LABEL|" + label,
                "WEBVALUE|" + WINDOW + "|" + CODE + "|^0?$|" + PAGE_TIMEOUT_MS,
                "WEBKEY|" + WINDOW + "|" + CODE + "|^a" + supplier + "{Tab}",
                "WEBVALUE|" + WINDOW + "|" + NAME + "|\\S|" + PAGE_TIMEOUT_MS,
                "WEBVALUE|" + WINDOW + "|" + CODE + "|^0*" + supplier + "$|5000");
    }
}
