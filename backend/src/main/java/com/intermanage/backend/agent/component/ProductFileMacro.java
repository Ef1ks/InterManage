package com.intermanage.backend.agent.component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Makro wczytujące do Mercalys pliki nowych i zmienionych artykułów (CADBEZP), które agent zapisał w folderze:
 * Cadencier → Cadencier Bezpośredni → Instalacja (dostawca, plik), na „Wszystkie artykuły” poprawka artykułów z błędem
 * (Ano. inne niż N: kod CN {@value #CN} i stawka VAT z pliku), Wybór wszystkich i Integracja zaznaczonych z zamknięciem
 * PDF-a. Polecenia odtwarzacza od 0.68. Dostawcy bazy z plików (538, 88110) mają na czas wczytywania Pochodz. 2
 * ({@link SupplierOriginMacro}): zmiana jest przed krokami, a powrót na 1 po nich, więc wznowione makro robi oba.
 */
public final class ProductFileMacro {

    /** Polecenia WEBFIXCN, WEBVATCODE i STOP. */
    public static final int PLAYER_MINOR = 68;
    static final String CN = "99999980";
    /** Kody stawek VAT w Mercalys. */
    private static final Map<String, String> VAT_CODES = Map.of("23", "1", "8", "2", "5", "6");

    private static final String FILE_PREFIX = "# Plik: ";
    private static final Pattern FILE_LINE = Pattern.compile("(?m)^" + FILE_PREFIX + "(.+?)\\r?$");

    private static final String WINDOW = "Mercalys";
    private static final String DIALOG = "Les Mousquetaires";
    /** Pytanie i komunikat (BoiteAlerte.aspx nie ma tytułu „Les Mousquetaires”). */
    private static final String ANY_DIALOG = "ahk_class Internet Explorer_TridentDlgFrame";
    private static final String ANY_ALERT = "BoiteAlerte";
    private static final int PAGE_TIMEOUT_MS = 30000;
    private static final int FILE_DIALOG_MS = 60000;
    /** Wczytanie dużego pliku i zaznaczenie wszystkich artykułów. */
    private static final int WORK_TIMEOUT_MS = 600000;
    /** Integracja kończy się PDF-em; w sklepie potrafi trwać 30 min, więc 45 min z zapasem. */
    private static final int INTEGRATION_TIMEOUT_MS = 2700000;
    private static final int RELOAD_MS = 1500;
    /** Otwarcie ekranu z menu: tyle razy klik z czekaniem, potem ostatni klik z dłuższym; razem do ok. 4,5 min. */
    private static final int MENU_ATTEMPTS = 3;
    private static final int MENU_WAIT_MS = 45000;
    private static final int MENU_LAST_WAIT_MS = 120000;
    /** Pytanie przy otwieraniu ekranu: na zmianę szukanie pytania i ekranu, razem {@value #MENU_WAIT_MS} ms. */
    private static final int QUESTION_WAIT_MS = 3000;
    private static final int SCREEN_CHECK_MS = 2000;
    private static final int QUESTION_ROUNDS = MENU_WAIT_MS / (QUESTION_WAIT_MS + SCREEN_CHECK_MS);

    private static final String TAB = "mnTp_CADENCIER";
    private static final String MENU = "mnTv_CADENCIER_CadencierDirect";
    private static final String INSTALL_MENU = "mnTv_CADENCIER_ca-e010_InstallationDirect";
    private static final String ARTICLES_MENU = "mnTv_CADENCIER_ca-e013_TousLesArticles";
    private static final String INTEGRATE_MENU = "mnTv_CADENCIER_ca-e022_IntegrationDeLaSelectionDirect";
    private static final String SUPPLIER_FIELD = "lstZ4_Fournisseur_TxtBox";
    /** Cały cadencier dostawcy: zaznaczone usuwałoby jego artykuły spoza pliku, więc musi zostać odznaczone. */
    private static final String COMPLETE = "chkZ7_CadComplet_CheckBox1";
    private static final String APPROVE = "btnB2_Valider_LnkBouton";
    private static final String INSTALLED_TEXT = "Instalacja powiod";
    private static final String NOT_EMPTY_TEXT = "nie jest puste";
    private static final String SELECT = "btnB4_Sel_LnkBouton";
    private static final String INTEGRATE = "btnB2_Integrer_LnkBouton";

    /** Plik do wczytania; {@code articles}: {@code EAN;procent VAT}. */
    public record File(String path, String supplierCode, List<String> articles) {
    }

    private ProductFileMacro() {
    }

    /** {@code files} od najstarszego. */
    public static String build(List<File> files) {
        List<String> out = new ArrayList<>();
        out.add("# Nowe artykuły, pliki: " + files.size());
        out.add(ReportSaveMacro.OPEN_LINE);
        List<String> base = SupplierOriginMacro.BASE_SUPPLIERS.stream()
                .filter(code -> files.stream().anyMatch(file -> code.equals(supplierCode(file.supplierCode()))))
                .toList();
        base.forEach(code -> out.addAll(SupplierOriginMacro.toOrdinary(code)));
        for (int i = 0; i < files.size(); i++) {
            steps(out, files.get(i), i + 1);
        }
        out.add(MacroSteps.END);
        base.forEach(code -> out.addAll(SupplierOriginMacro.toBase(code)));
        out.add("WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
    }

    /** Pliki makra: agent sprawdza przed startem, czy wszystkie są w folderze. */
    public static List<String> files(String macro) {
        return FILE_LINE.matcher(macro).results().map(match -> match.group(1)).toList();
    }

    public static String path(String folder, String fileName) {
        return folder.strip().replaceAll("\\\\+$", "") + "\\" + fileName;
    }

    /** Kod dostawcy do makra (same cyfry bez zer wiodących) albo {@code null}. */
    public static String supplierCode(String code) {
        String digits = code == null ? "" : code.strip().replaceFirst("^0+", "");
        return digits.matches("\\d{1,8}") ? digits : null;
    }

    private static void steps(List<String> out, File file, int number) {
        String supplier = supplierCode(file.supplierCode());
        if (supplier == null) {
            throw new IllegalArgumentException("Nieprawidłowy numer dostawcy: " + file.supplierCode());
        }
        String installed = "ZAINSTALOWANE_" + number;
        String stopped = "KOMUNIKAT_" + number;
        // Krok przed linią pliku: wznowione makro wymaga tylko swoich plików.
        out.add(MacroSteps.step("plik " + file.path().substring(file.path().lastIndexOf('\\') + 1) + ", dostawca "
                + supplier));
        out.add(FILE_PREFIX + file.path());
        out.add("WEBENSURE|" + WINDOW + "|" + MENU + "|" + TAB);
        // Po wejściu w Instalację bywa pytanie „Bieżące cadencier nie jest puste! Czy chcesz kontynuować?”: Tak
        // (artykuły spoza pliku zatrzymają potem WEBFIXCN, więc nic cudzego nie przejdzie po cichu). Pytanie zasłania
        // ekran, więc odpowiedź idzie już w trakcie otwierania, a drugi raz, gdy pokaże się dopiero nad ekranem.
        String notEmpty = "WEBDIALOG|" + DIALOG + "|" + NOT_EMPTY_TEXT + "|Oui|" + QUESTION_WAIT_MS;
        out.addAll(openScreen(INSTALL_MENU, SUPPLIER_FIELD, "instalacja-" + number, notEmpty));
        out.addAll(List.of(
                notEmpty,
                "WEBPAGE|" + WINDOW + "|ca-e010|" + SUPPLIER_FIELD + "|" + PAGE_TIMEOUT_MS,
                "SLEEP|" + RELOAD_MS,
                "WEBKEY|" + WINDOW + "|" + SUPPLIER_FIELD + "|^a" + supplier + "{Enter}",
                "SLEEP|" + RELOAD_MS,
                "WEBPAGE|" + WINDOW + "|ca-e010|" + APPROVE + "|" + PAGE_TIMEOUT_MS,
                "WEBVALUE|" + WINDOW + "|" + SUPPLIER_FIELD + "|^0*" + supplier + "$|10000",
                "WEBVALUE|" + WINDOW + "|" + COMPLETE + "|^nie$|5000",
                "WEBCLICK|" + WINDOW + "|" + APPROVE,
                "FILEOPEN|" + file.path() + "|" + FILE_DIALOG_MS,
                // Po wczytaniu zawsze komunikat: z pytaniem o konflikty (Nie) albo sam wynik; inny wymaga człowieka.
                "WEBPAGE|" + WINDOW + "|ca-e013|" + SELECT + "|" + WORK_TIMEOUT_MS
                        + "|" + ANY_DIALOG + "|" + INSTALLED_TEXT + "|Non|" + installed
                        + "|" + ANY_DIALOG + "|" + INSTALLED_TEXT + "|Fermer|" + installed
                        + "|" + ANY_DIALOG + "|" + ANY_ALERT + "|Fermer|" + stopped,
                "WEBGOTO|" + installed,
                "LABEL|" + stopped,
                "STOP|Mercalys nie wczytał pliku " + file.path().substring(file.path().lastIndexOf('\\') + 1),
                "LABEL|" + installed,
                "SLEEP|" + RELOAD_MS));
        out.addAll(openScreen(ARTICLES_MENU, SELECT, "artykuly-" + number, null));
        out.addAll(List.of(
                "WEBPAGE|" + WINDOW + "|ca-e013|" + SELECT + "|" + PAGE_TIMEOUT_MS,
                "WEBVATCODE"));
        for (String article : file.articles()) {
            String[] parts = article.split(";", 2);
            String vat = parts.length < 2 ? null : VAT_CODES.get(parts[1]);
            if (vat != null && parts[0].matches("\\d{1,14}")) {
                out.add("WEBVATCODE|" + parts[0] + "|" + vat);
            }
        }
        out.addAll(List.of(
                "WEBFIXCN|" + WINDOW + "|ca-e013|" + SELECT + "|Ano.|N|ca-e018|txtZ03_CodeEAN_TxtBox|txt_CodeCn_TxtBox|"
                        + CN + "|lstZ35_TVA_TxtBox|btnB3_Valider_LnkBouton|" + DIALOG + "|zachowa|Oui|"
                        + "btnB1_Retour_LnkBouton|"
                        // Artykuł dowiązany otwiera się na innej karcie (od odtwarzacza 0.75, starszy pomija te pola).
                        + "ca-e019|txtZ02_EAN_TxtBox|lstZ10_TVA_TxtBox|btnB4_Valider_LnkBouton",
                "WEBCLICK|" + WINDOW + "|" + SELECT,
                "WEBPAGE|" + WINDOW + "|ca-e016|" + APPROVE + "|" + PAGE_TIMEOUT_MS,
                "WEBCLICK|" + WINDOW + "|" + APPROVE,
                "WEBPAGE|" + WINDOW + "|ca-e013|" + SELECT + "|" + WORK_TIMEOUT_MS,
                "SLEEP|" + RELOAD_MS));
        out.addAll(openScreen(INTEGRATE_MENU, INTEGRATE, "integracja-" + number, null));
        out.addAll(List.of(
                "WEBPAGE|" + WINDOW + "|ca-e022|" + INTEGRATE + "|" + PAGE_TIMEOUT_MS,
                "WEBCLICK|" + WINDOW + "|" + INTEGRATE,
                // Na tym samym przycisku w kodach MEA bywa pytanie o integrację.
                "WEBDIALOG|" + DIALOG + "|integracj|Oui|3000",
                "PDFCLOSE|" + INTEGRATION_TIMEOUT_MS));
    }

    /**
     * Ekran z menu Cadencier. Po wczytaniu pliku Mercalys jeszcze pracuje: wolno otwiera listę albo po cichu odrzuca
     * klik, a WEBOPEN z oczekiwanym elementem klika od nowa co 5 s i po 4 razach zatrzymuje makro (51 artykułów,
     * 16.12.2026). Tu klik jest powtarzany dopiero po {@value #MENU_WAIT_MS} ms bez ekranu.
     * {@code question}: linia odpowiadająca na pytanie, które może stanąć przed ekranem, albo {@code null}.
     */
    private static List<String> openScreen(String menuItem, String expected, String label, String question) {
        String open = "WEBOPEN|" + WINDOW + "|" + MENU + "|" + menuItem;
        List<String> out = new ArrayList<>();
        for (int attempt = 1; attempt <= MENU_ATTEMPTS; attempt++) {
            String retry = label + "-proba-" + (attempt + 1);
            out.add(open);
            if (question == null) {
                out.add("WEBIFSEEN|" + WINDOW + "|" + expected + "|" + retry + "|" + MENU_WAIT_MS);
                out.add("WEBGOTO|" + label + "-otwarte");
            } else {
                answerWhileOpening(out, expected, label, attempt, question);
            }
            out.add("LABEL|" + retry);
        }
        out.add(open);
        if (question != null) {
            answerWhileOpening(out, expected, label, MENU_ATTEMPTS + 1, question);
        }
        out.add("WEBWAIT|" + WINDOW + "|" + expected + "||" + MENU_LAST_WAIT_MS);
        out.add("LABEL|" + label + "-otwarte");
        return out;
    }

    /** Pytanie i ekran sprawdzane na zmianę: otwarty ekran = przeskok, bez niego makro idzie dalej po ostatniej rundzie. */
    private static void answerWhileOpening(List<String> out, String expected, String label, int attempt,
            String question) {
        for (int round = 1; round <= QUESTION_ROUNDS; round++) {
            String next = label + "-pytanie-" + attempt + "-" + round;
            out.add(question);
            out.add("WEBIFSEEN|" + WINDOW + "|" + expected + "|" + next + "|" + SCREEN_CHECK_MS);
            out.add("WEBGOTO|" + label + "-otwarte");
            out.add("LABEL|" + next);
        }
    }
}
