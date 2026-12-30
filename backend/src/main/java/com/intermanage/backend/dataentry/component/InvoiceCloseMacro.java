package com.intermanage.backend.dataentry.component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Makro zamknięcia faktur składane przez serwer (agent sklepu wykonuje tylko makra z serwera): te same polecenia co
 * {@code buildDeliveryMacro} w {@code mercalys-macro.ts}; zmiana ekranów Mercalys = zmiana w obu miejscach.
 *
 * <p>Integracja plików PZ, kody na bonach z listy bez Nr Zamów, Nr BL w nagłówkach i zamknięcie dostaw. Okno
 * „Zamknąć dostawy?” odtwarzacz pokazuje tylko przy makrze ze schowka: makro z agenta (z {@code #RESULT}) zatwierdził
 * już zlecający na stronie, a przy komputerze nikt by okna nie zamknął. Wymaga odtwarzacza od 0.67.
 */
public final class InvoiceCloseMacro {

    private static final String WINDOW = "Mercalys";
    private static final String PROGRAM_WINDOW = ReportSaveMacro.PROGRAM_WINDOW;
    private static final String PDF_WINDOW = "ahk_class AcrobatSDIWindow";
    private static final int PDF_TIMEOUT_MS = 20000;
    /** Co tyle zamkniętych dostaw bony są drukowane albo zamykane (#PDFBATCH). */
    private static final int PDF_BATCH = 5;
    private static final String DIALOG = "Les Mousquetaires";
    private static final String GRID = "dgDetail";
    /** Integracja wielu plików trwa kilka minut (2 min było za mało), więc czekamy do 15 min; jak buildDeliveryMacro. */
    private static final int INTEGRATION_TIMEOUT_MS = 900000;
    private static final int PAGE_TIMEOUT_MS = 30000;
    private static final int AFTER_RESULT_BACK_MS = 1500;

    private static final String PURCHASES_TAB = "mnTp_ACHAT";
    /** Zakładka Artykuł na górnym pasku: po zamknięciu makro przechodzi na nią. */
    private static final String ARTICLE_TAB = "mnTp_ARTICLE";
    private static final String DIRECT_DELIVERIES = "mnTv_ACHAT_BlFournisseursDirects";
    private static final String INTEGRATION = "mnTv_ACHAT_na-e014_IntegrationFichiersBl";
    private static final String BL_SCREEN = "mnTv_ACHAT_ac-e082_GestionDesBl";
    private static final String ORDERS = "mnTv_ACHAT_Commande";
    private static final String ORDER_ENTRY = "mnTv_ACHAT_ac-e011_SaisieCommandeCompleteCmd";

    private static final String INTEGRATION_CONFIRM_TEXT = "interacj";
    private static final String INTEGRATION_RESULT_PAGE = "na-e015";
    private static final String INTEGRATION_RESULT = "btnB1_Retour_LnkBouton";
    /** Nagłówek treści tej strony na końcu raportu makra (RetiloDo od 1.55, starsze pomijają linię). */
    static final String INTEGRATION_REPORT = "Wynik integracji plików";
    /** Okno komunikatu Mercalys (bez tytułu) na ekranie integracji: brak plików albo zajęta operacja. */
    private static final String INTEGRATION_ALERT_WINDOW = "ahk_class Internet Explorer_TridentDlgFrame";
    private static final String INTEGRATION_EMPTY_TEXT = "brak PZ";
    /** „Operacja na-e014 zabroniona: … w trakcie przetwarzania przez użytkownika …”: integruje już ktoś inny. */
    private static final String INTEGRATION_BUSY_TEXT = "trakcie przetwarzania";
    private static final String INTEGRATION_ALERT_BUTTON = "Fermer";
    /** Zajęta integracja: następna próba po minucie, razem ok. pół godziny (makro sklepu może trwać najwyżej 2 h). */
    private static final int INTEGRATION_ATTEMPTS = 30;
    private static final int INTEGRATION_BUSY_PAUSE_MS = 60000;

    private static final int BL_ORDER_COLUMN = 10;
    private static final String BL_CREATE_CODE = "btnB4_CreationCommande_LnkBouton";
    private static final String BL_NEXT_PAGE = "pgrDetail_ibtSuivant";
    private static final String BL_CONFIRM_TEXT = "wygenerowane";
    private static final String BL_CONFIRM_BUTTON = "Fermer";
    private static final int BL_OPEN_ATTEMPTS = 4;
    private static final int BL_OPEN_WAIT_MS = 15000;
    private static final int BL_RETRY_PAUSE_MS = 5000;
    private static final int BL_LAST_WAIT_MS = 60000;

    private static final String ORDER_CRITERION = "lstZ1_Critere_TxtBox";
    private static final String ORDER_CRITERION_KEYS = "3{Enter}";
    private static final int ORDER_NUMBER_COLUMN = 1;
    private static final int ORDER_IDENTIFICATION_COLUMN = 12;
    private static final String ORDER_HEADER = "btnB11_Entete_LnkBouton";
    private static final String ORDER_IDENTIFICATION_FIELD = "txtZ16_IdentificationCde_TxtBox";
    private static final String ORDER_SAVE_HEADER = "btnB4_Valider_LnkBouton";
    private static final String ORDER_SAVE_HEADER_TEXT = "zachowa";
    private static final String ORDER_CLOSE = "btnB3_Cloturer_LnkBouton";
    private static final String ORDER_CLOSE_TEXT = "zamkn";
    private static final String ORDER_PRINT_CHECKBOX = "chkP1_BonValo_CheckBox1";
    private static final String ORDER_APPROVE_CLOSE = "btnP1_Valider_LnkBouton";
    private static final String ORDER_FIRST_PAGE = "pgrDetail_ibtPremier";
    private static final String ORDER_NEXT_PAGE = "pgrDetail_ibtSuivant";

    public static final int PLAYER_MINOR = 67;

    /** Numer faktury i kod dostawcy trafiają do linii makra: bez separatora pól i końców linii. */
    private static final Pattern UNSAFE = Pattern.compile("[|\\r\\n]");

    /** Faktura do zamknięcia: numer i kod dostawcy; pusty kod = makro nie sprawdza dostawcy. */
    public record Document(String number, String supplierCode) {
    }

    private InvoiceCloseMacro() {
    }

    /** Czy numer i kod dostawcy da się wpisać w makro. */
    public static boolean fits(Document document) {
        return document.number() != null && !document.number().isBlank()
                && !UNSAFE.matcher(document.number()).find()
                && (document.supplierCode() == null || !UNSAFE.matcher(document.supplierCode()).find());
    }

    public static String build(List<Document> documents, boolean print) {
        List<String> out = new ArrayList<>();
        out.add("# Zamknięcie faktur: " + documents.size());
        for (Document document : documents) {
            if (!fits(document)) {
                throw new IllegalArgumentException("Niedozwolony numer faktury: " + document.number());
            }
            out.add("WEBLIST|" + (document.supplierCode() == null ? "" : document.supplierCode()) + "|"
                    + document.number());
        }
        out.add(ReportSaveMacro.OPEN_LINE);
        out.addAll(integrate());
        out.addAll(List.of(
                "SLEEP|" + AFTER_RESULT_BACK_MS,
                // Po integracji strona potrafi się wczytywać dłużej niż 10 s klików w menu („Nie ma przycisku”).
                "WEBWAIT|" + WINDOW + "|" + PURCHASES_TAB + "||" + PAGE_TIMEOUT_MS));
        out.addAll(openBlScreen());
        out.addAll(List.of(
                "WEBROWS|" + WINDOW + "|" + GRID + "|" + BL_ORDER_COLUMN + "|" + BL_CREATE_CODE + "|" + BL_NEXT_PAGE
                        + "|" + documents.size() + "|" + DIALOG + "|" + BL_CONFIRM_TEXT + "|" + BL_CONFIRM_BUTTON,
                "WEBOPEN|" + WINDOW + "|" + ORDERS + "|" + ORDER_ENTRY + "|" + ORDER_CRITERION,
                "WEBWAIT|" + WINDOW + "|" + ORDER_CRITERION,
                "WEBKEY|" + WINDOW + "|" + ORDER_CRITERION + "|" + ORDER_CRITERION_KEYS,
                "WEBWAIT|" + WINDOW + "|" + ORDER_HEADER,
                "WEBHEADERS|" + WINDOW + "|" + GRID + "|" + ORDER_NUMBER_COLUMN + "|" + ORDER_IDENTIFICATION_COLUMN
                        + "|" + ORDER_HEADER + "|" + ORDER_IDENTIFICATION_FIELD + "|" + ORDER_SAVE_HEADER + "|"
                        + DIALOG + "|" + ORDER_SAVE_HEADER_TEXT + "|Oui|" + ORDER_FIRST_PAGE + "|" + ORDER_NEXT_PAGE,
                // Od odtwarzacza 0.76 bony co 5 dostaw drukowane / zamykane w trakcie (50 otwartych PDF-ów było
                // blisko limitu Acrobata); starszy odtwarzacz pomija tę linię komentarza.
                "#PDFBATCH|" + (print ? "PDFPRINTALL" : "WINCLOSEALL") + "|" + PDF_WINDOW + "|" + PDF_BATCH,
                "WEBCLOSE|" + WINDOW + "|" + GRID + "|" + ORDER_NUMBER_COLUMN + "|" + ORDER_IDENTIFICATION_COLUMN
                        + "|" + ORDER_CLOSE + "|" + DIALOG + "|" + ORDER_CLOSE_TEXT + "|Oui|" + ORDER_PRINT_CHECKBOX
                        + "|" + ORDER_APPROVE_CLOSE + "|" + ORDER_FIRST_PAGE + "|" + ORDER_NEXT_PAGE,
                (print ? "PDFPRINTALL" : "WINCLOSEALL") + "|" + PDF_WINDOW + "|" + PDF_TIMEOUT_MS,
                // Na koniec zakładka Artykuł: Mercalys nie zostaje na ekranie Wprowadzania zamówień.
                "WEBCLICK|" + WINDOW + "|" + ARTICLE_TAB,
                "WINMIN|" + PROGRAM_WINDOW));
        return String.join("\r\n", out) + "\r\n";
    }

    /**
     * To samo zamknięcie jeszcze raz, po błędzie: faktury i wydruk z nieudanego makra, ekrany aktualne. Bezpieczne od
     * początku, bo makro pomija nagłówki już wpisane i dostawy już zamknięte.
     */
    public static String again(String macro) {
        List<Document> documents = new ArrayList<>();
        boolean print = false;
        for (String line : macro.split("\\R")) {
            String[] parts = line.split("\\|", -1);
            if (parts[0].equals("WEBLIST")) {
                documents.add(new Document(parts[2], parts[1]));
            }
            print |= parts[0].equals("PDFPRINTALL");
        }
        return build(documents, print);
    }

    /**
     * Integracja plików PZ. Gdy robi ją już ktoś inny, Mercalys pokazuje „w trakcie przetwarzania przez użytkownika”
     * (zwykle zaraz po kliku w menu): komunikat jest zamykany, a wejście powtarzane co minutę. Przeskoki odtwarzacza idą
     * tylko w dół, więc próby są rozwinięte; po ostatniej makro staje z opisem.
     */
    static List<String> integrate() {
        List<String> out = new ArrayList<>();
        for (int attempt = 1; attempt <= INTEGRATION_ATTEMPTS; attempt++) {
            String busyLabel = "integracja-zajeta-" + attempt;
            String busy = "|" + INTEGRATION_ALERT_WINDOW + "|" + INTEGRATION_BUSY_TEXT + "|" + INTEGRATION_ALERT_BUTTON
                    + "|" + busyLabel;
            out.add("WEBENSURE|" + WINDOW + "|" + DIRECT_DELIVERIES + "|" + PURCHASES_TAB);
            out.add("WEBOPEN|" + WINDOW + "|" + DIRECT_DELIVERIES + "|" + INTEGRATION);
            out.add("WEBPAGE|" + DIALOG + "|.aspx|Oui|" + PAGE_TIMEOUT_MS + busy);
            out.add("WEBWAIT|" + DIALOG + "|Oui|" + INTEGRATION_CONFIRM_TEXT + "|" + PAGE_TIMEOUT_MS);
            out.add("WEBCLICK|" + DIALOG + "|Oui");
            out.add("WEBPAGE|" + WINDOW + "|" + INTEGRATION_RESULT_PAGE + "|" + INTEGRATION_RESULT + "|"
                    + INTEGRATION_TIMEOUT_MS + "|" + INTEGRATION_ALERT_WINDOW + "|" + INTEGRATION_EMPTY_TEXT + "|"
                    + INTEGRATION_ALERT_BUTTON + "|bez-integracji" + busy);
            // Treść wyniku do raportu: po Powrót znika, a bez niej nie wiadomo, czemu Mercalys odrzucił plik (30.12.2026).
            out.add("#WEBTEXT|" + WINDOW + "|" + INTEGRATION_RESULT_PAGE + "|" + INTEGRATION_REPORT);
            out.add("WEBCLICK|" + WINDOW + "|" + INTEGRATION_RESULT);
            out.add("WEBGOTO|bez-integracji");
            out.add("LABEL|" + busyLabel);
            if (attempt < INTEGRATION_ATTEMPTS) {
                out.add("SLEEP|" + INTEGRATION_BUSY_PAUSE_MS);
            }
        }
        // Okna pytania tu nie ma: pierwsza linia dopisuje powód do raportu, druga zatrzymuje makro z tym raportem.
        out.add("WEBIFSEEN|" + DIALOG + "|Oui|integracja-stop|1000|Integracja plików PZ jest zajęta przez innego "
                + "użytkownika Mercalys (" + INTEGRATION_ATTEMPTS + " prób co minutę). Wznów, gdy się skończy.");
        out.add("LABEL|integracja-stop");
        out.add("WEBPAGE|" + DIALOG + "|.aspx|Oui|1000");
        out.add("LABEL|bez-integracji");
        return out;
    }

    /**
     * Obsługa BL po integracji. Mercalys po integracji jeszcze pracuje i po cichu odrzuca klik w menu: przy 4 klikach co
     * 5 s (sam WEBOPEN) makro padało raz dziennie na „nie pojawił się btnB4_CreationCommande”, a ponowione po 2 min
     * przechodziło (produkcja 7-12.12.2026). Klik z czekaniem i przerwą jest więc powtarzany, a ostatnia próba
     * (WEBOPEN z oczekiwanym przyciskiem i dłuższym czekaniem) zatrzymuje makro z opisem; razem ok. 2,5 min.
     */
    static List<String> openBlScreen() {
        List<String> out = new ArrayList<>();
        for (int attempt = 1; attempt <= BL_OPEN_ATTEMPTS; attempt++) {
            String retry = "bl-proba-" + (attempt + 1);
            out.add("WEBOPEN|" + WINDOW + "|" + DIRECT_DELIVERIES + "|" + BL_SCREEN);
            out.add("WEBIFSEEN|" + WINDOW + "|" + BL_CREATE_CODE + "|" + retry + "|" + BL_OPEN_WAIT_MS);
            out.add("WEBGOTO|bl-otwarte");
            out.add("LABEL|" + retry);
            out.add("SLEEP|" + BL_RETRY_PAUSE_MS);
        }
        out.add("WEBOPEN|" + WINDOW + "|" + DIRECT_DELIVERIES + "|" + BL_SCREEN + "|" + BL_CREATE_CODE);
        out.add("WEBWAIT|" + WINDOW + "|" + BL_CREATE_CODE + "||" + BL_LAST_WAIT_MS);
        out.add("LABEL|bl-otwarte");
        return out;
    }
}
