package com.intermanage.backend.agent.component;

import java.util.ArrayList;
import java.util.List;

import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.dataentry.component.InventoryFile;
import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Plik inwentaryzacji wczytany do inwentury w Mercalys: St.Mag. → Inwentura → Pobranie danych z kolektora (st-e019),
 * numer inwentury, Zatwierdź, Przenośny → Historia, opracowanie wiersza ze znacznikiem pliku
 * ({@link InventoryFile#station}), „Przetworzyć plik ponownie?” Tak, PDF do drukarki (albo zamknięty), „Wszystkie
 * zintegrowane artykuły” Zamknij.
 *
 * <p>Gdy okno Przenośnego jest już otwarte przy tej samej inwenturze, makro zaczyna od Historii; przy innej zamyka je
 * i idzie od menu, żeby plik nie wszedł do cudzej inwentury.
 *
 * <p>Dwa kroki ({@code #STEP}) mówią po błędzie, czy plik mógł już wejść: drugi zaczyna się tuż przed Tak. Mercalys
 * dodaje ilości z każdego opracowania, więc powtórzenie po drugim kroku mogłoby policzyć towar dwa razy.
 */
public final class InventoryMacro {

    public static final int MAX_COPIES = 9;
    /** Tyle kroków skończonych przed błędem oznacza, że pliku na pewno nie wczytano. */
    public static final int SAFE_STEPS = 0;

    private static final String WINDOW = "Mercalys";
    private static final String DIALOG = "Les Mousquetaires";
    /** Komunikat końcowy nie ma tytułu „Les Mousquetaires”. */
    private static final String ALERT_WINDOW = "ahk_class Internet Explorer_TridentDlgFrame";
    private static final String PDF_WINDOW = "ahk_class AcrobatSDIWindow";
    private static final int SEEN_TIMEOUT_MS = 700;
    private static final int PAGE_TIMEOUT_MS = 30000;
    private static final int FILE_TIMEOUT_MS = 60000;
    /** Opracowanie dużego pliku. */
    private static final int WORK_TIMEOUT_MS = 180000;
    private static final int AFTER_CLICK_SLEEP_MS = 1500;

    private static final String STOCK_TAB = "mnTp_STOCK";
    private static final String INVENTORY_MENU = "mnTv_STOCK_Inventaire";
    private static final String DOWNLOAD_ITEM = "mnTv_STOCK_st-e019_DechargementPortable";
    private static final String NUMBER_FIELD = "lstZ1_Numero_TxtBox";
    private static final String DATE_FIELD = "txdZ4_Date_TxtBox";
    /** Pole tylko z ekranu pobierania do inwentury: to samo okno Przenośnego otwierają też protokoły i zmiany cen. */
    private static final String SCREEN_FIELD = "txt_LibelleListe_TxtBox";
    private static final String APPROVE_BUTTON = "btnB3_Valider_LnkBouton";
    private static final String HISTORY_BUTTON = "btnHistorique_LnkBouton";
    private static final String PORTABLE_BACK = "btnRetour_LnkBouton";
    private static final String HISTORY_BACK = "btnRetourHisto_LnkBouton";
    private static final String HISTORY_GRID = "dgHisto";
    private static final String PROCESS = "ImgButtonTraiter_ImageButton1";
    private static final String NEXT_PAGE = "pgrDetail_ibtSuivant";
    private static final int HISTORY_PAGES = 30;
    private static final String PROCESS_TEXT = "ponownie";
    private static final String DONE_TEXT = "Wszystkie zintegrowane";
    private static final String CLOSE_ALERT = "Fermer";

    private static final String NO_HISTORY = "bez-historii";
    private static final String CLOSE_PORTABLE = "zamknij-przenosny";
    private static final String MENU = "od-menu";
    private static final String NO_INVENTORY = "brak-inwentury";
    private static final String HISTORY = "historia";
    private static final String MISSING = "brak-pliku";
    private static final String DONE = "koniec";

    private InventoryMacro() {
    }

    /** {@code number}: numer inwentury w Mercalys; {@code copies}: kopie wydruku, 0 = PDF tylko zamknięty. */
    public static String build(String fileName, String folder, int number, int copies) {
        String station = InventoryFile.station(fileName);
        if (station == null) {
            throw new IllegalArgumentException("To nie jest plik inwentaryzacji ze znacznikiem: " + fileName);
        }
        if (copies < 0 || copies > MAX_COPIES) {
            throw new IllegalArgumentException("Liczba kopii od 0 do " + MAX_COPIES);
        }
        if (folder == null || folder.isBlank() || folder.contains("|")) {
            throw new IllegalArgumentException("Niedozwolony folder protokołów: " + folder);
        }
        if (number < 1 || number > 99_999_999) {
            throw new IllegalArgumentException("Niedozwolony numer inwentury: " + number);
        }
        String numberPattern = "^0*" + number + "$";
        String base = fileName.substring(0, fileName.length() - ".Traite0".length());

        List<String> out = new ArrayList<>();
        out.add("# Inwentaryzacja " + station + " do inwentury " + number + " z pliku " + fileName
                + (copies > 0 ? ", wydruk: " + copies + " kop." : ", bez wydruku"));
        // Pierwsze polecenie musi być z listy odtwarzacza (patrz ProtocolMacro).
        out.add("SLEEP|100");
        out.add("FILEWAIT|" + folder.strip() + "|^" + base + "\\.traite[0-9]+$|" + FILE_TIMEOUT_MS
                + "|W folderze programu sklepu nie ma pliku " + fileName + ". Do inwentury nic nie wczytano.");
        out.addAll(List.of(
                ReportSaveMacro.OPEN_LINE,
                MacroSteps.step("wybór inwentury " + number),
                // Otwarta historia: z powrotem do Przenośnego, bo lista mogła powstać przed naszym plikiem.
                "WEBIFSEEN|" + WINDOW + "|" + HISTORY_BACK + "|" + NO_HISTORY + "|" + SEEN_TIMEOUT_MS,
                "WEBCLICK|" + WINDOW + "|" + HISTORY_BACK,
                "WEBWAIT|" + WINDOW + "|" + HISTORY_BUTTON + "||" + PAGE_TIMEOUT_MS,
                "LABEL|" + NO_HISTORY,
                "WEBIFSEEN|" + WINDOW + "|" + HISTORY_BUTTON + "|" + MENU + "|" + SEEN_TIMEOUT_MS,
                "WEBIFSEEN|" + WINDOW + "|" + SCREEN_FIELD + "|" + CLOSE_PORTABLE + "|" + SEEN_TIMEOUT_MS,
                "WEBIFVALUE|" + WINDOW + "|" + NUMBER_FIELD + "|" + numberPattern + "|" + CLOSE_PORTABLE + "|"
                        + SEEN_TIMEOUT_MS,
                "WEBGOTO|" + HISTORY,
                "LABEL|" + CLOSE_PORTABLE,
                "WEBCLICK|" + WINDOW + "|" + PORTABLE_BACK,
                "SLEEP|" + AFTER_CLICK_SLEEP_MS,
                "LABEL|" + MENU,
                "WEBENSURE|" + WINDOW + "|" + INVENTORY_MENU + "|" + STOCK_TAB,
                "WEBOPEN|" + WINDOW + "|" + INVENTORY_MENU + "|" + DOWNLOAD_ITEM,
                "SLEEP|" + AFTER_CLICK_SLEEP_MS,
                "WEBWAIT|" + WINDOW + "|" + SCREEN_FIELD + "||" + PAGE_TIMEOUT_MS,
                "WEBKEY|" + WINDOW + "|" + NUMBER_FIELD + "|^a" + number + "{Enter}",
                "SLEEP|" + AFTER_CLICK_SLEEP_MS,
                // Data inwentury wypełnia się tylko przy numerze, który Mercalys zna.
                "WEBIFVALUE|" + WINDOW + "|" + DATE_FIELD + "|^\\d{2}/\\d{2}/\\d{2,4}$|" + NO_INVENTORY + "|10000",
                "WEBVALUE|" + WINDOW + "|" + NUMBER_FIELD + "|" + numberPattern,
                "WEBCLICK|" + WINDOW + "|" + APPROVE_BUTTON,
                "WEBWAIT|" + WINDOW + "|" + HISTORY_BUTTON + "||" + PAGE_TIMEOUT_MS,
                "LABEL|" + HISTORY,
                "WEBCLICK|" + WINDOW + "|" + HISTORY_BUTTON,
                "WEBWAIT|" + WINDOW + "|" + HISTORY_GRID + "||" + PAGE_TIMEOUT_MS,
                "WEBROWBUTTON|" + WINDOW + "|" + HISTORY_GRID + "|i)(?<![A-Z0-9])" + station + "(?![A-Z0-9])|"
                        + PROCESS + "|" + MISSING + "|inwentaryzacja " + station + "|" + NEXT_PAGE + "|"
                        + HISTORY_PAGES + "|" + PAGE_TIMEOUT_MS,
                "WEBWAIT|" + DIALOG + "|Oui|" + PROCESS_TEXT + "|" + PAGE_TIMEOUT_MS,
                // PDF-y otwarte wcześniej nie mogą pójść do drukarki razem z naszym.
                "WINCLOSEALL|" + PDF_WINDOW + "|0",
                MacroSteps.step("wczytanie pliku " + station),
                "WEBCLICK|" + DIALOG + "|Oui",
                copies > 0 ? "PDFPRINTALL|" + PDF_WINDOW + "|" + WORK_TIMEOUT_MS + "|" + copies
                        : "WINCLOSEALL|" + PDF_WINDOW + "|" + WORK_TIMEOUT_MS,
                "WEBALERT|" + ALERT_WINDOW + "|" + DONE_TEXT + "|" + CLOSE_ALERT + "|" + WORK_TIMEOUT_MS,
                MacroSteps.END,
                "WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW,
                "WEBGOTO|" + DONE,
                "LABEL|" + NO_INVENTORY,
                "STOP|W Mercalys nie ma inwentury numer " + number
                        + ". Sprawdź numer w retilo: Magazyn i dane, Inwentaryzacja. Pliku nie wczytano.",
                "LABEL|" + MISSING,
                "STOP|W historii przenośnego nie ma pliku " + station + ". Pliku nie wczytano.",
                "LABEL|" + DONE));
        return String.join("\r\n", out) + "\r\n";
    }
}
