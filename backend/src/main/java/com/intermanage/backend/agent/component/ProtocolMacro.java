package com.intermanage.backend.agent.component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.intermanage.backend.common.component.ProtoFile;
import com.intermanage.backend.importguide.component.ReportSaveMacro;
import com.intermanage.backend.store.entity.ProtocolKind;

/**
 * Protokół (likwidacje, potrzeby sklepu, reklama, darowizna, reprezentacja, MM) wprowadzony w Mercalys z pliku PROTO,
 * który zapisaliśmy w folderze protokołów: St.Mag. → Protokół - obsługa (ve-e040), typ = numer protokołu (1-6), termin
 * płatności = dziś, Zatwierdź, „Utworzyć zapis ?” Tak, Szczegół (ve-e041), Przenośny → Historia, opracowanie wiersza
 * ze znacznikiem pliku w kolumnie Stacja ({@link ProtoFile#protocolStation}), „Przetworzyć plik ponownie?” Tak, „Brak
 * błędów” Fermer, Zakończ, „Czy na pewno chcesz zatwierdzić ten dokument?” Tak, PDF do drukarki domyślnej w podanej
 * liczbie kopii (albo tylko zamknięty), „Czy wydruk jest poprawny?” Tak.
 *
 * <p>Na początku makro sprawdza tylko, czy plik jest w folderze (albo jego podfolderze), z dowolną końcówką
 * {@code .TraiteN}: agent zapisuje go chwilę po zleceniu. Mercalys sam pliku nie wczytuje (11.12.2026: plik leżał z
 * {@code .Traite0}, a czekanie na {@code .Traite1} trwało do limitu); końcówkę zmienia opracowanie w historii
 * przenośnego.
 * Bez {@code ASK} przed Zakończ: makro zleca osoba, która właśnie zapisała protokół, albo kolektor. Polecenia
 * {@code FILEWAIT} i kopie w {@code PDFPRINTALL} ma odtwarzacz od {@value #PLAYER_VERSION}.
 */
public final class ProtocolMacro {

    public static final int PLAYER_MAJOR = 1;
    public static final int PLAYER_MINOR = 8;
    public static final String PLAYER_VERSION = "1.08";
    public static final int MAX_COPIES = 9;

    private static final String WINDOW = "Mercalys";
    private static final String DIALOG = "Les Mousquetaires";
    private static final String PDF_WINDOW = "ahk_class AcrobatSDIWindow";
    private static final int PAGE_TIMEOUT_MS = 30000;
    /** Agent zapisuje plik chwilę po zleceniu (dysk sieciowy bywa wolniejszy). */
    private static final int FILE_TIMEOUT_MS = 60000;
    private static final int FIRST_CLICK_TIMEOUT_MS = 10000;
    /** Opracowanie dużego protokołu. */
    private static final int WORK_TIMEOUT_MS = 180000;
    private static final int PDF_TIMEOUT_MS = 60000;
    private static final int AFTER_CONFIRM_SLEEP_MS = 1500;

    private static final String STOCK_TAB = "mnTp_STOCK";
    private static final String PROTOCOL_MENU_ITEM = "mnTv_VENTE_ve-e040_GestionProtocole";
    private static final String TYPE_FIELD = "lstZ2_TypeProtocole_TxtBox";
    private static final String DUE_DATE_FIELD = "txdZ6_DateEcheance_TxtBox";
    private static final String APPROVE_BUTTON = "btnB4_Valider_LnkBouton";
    private static final String CREATE_TEXT = "Utworzy";
    private static final String DETAIL_BUTTON = "btnB3_Detail_LnkBouton";
    private static final String PORTABLE_BUTTON = "btnB7_Portable_LnkBouton";
    private static final String HISTORY_BUTTON = "btnHistorique_LnkBouton";
    /** Historia przenośnego: te same id co historia w Pobraniu danych zmian cen ({@code PriceControlMacro}). */
    private static final String HISTORY_GRID = "dgHisto";
    private static final String PROCESS = "ImgButtonTraiter_ImageButton1";
    private static final String NEXT_PAGE = "pgrDetail_ibtSuivant";
    private static final int HISTORY_PAGES = 30;
    private static final String PROCESS_TEXT = "ponownie";
    private static final String NO_ERRORS_TEXT = "Brak b";
    private static final String CLOSE_ALERT = "Fermer";
    private static final String CLOSE_BUTTON = "btnB3_Cloturer_LnkBouton";
    private static final String CLOSE_TEXT = "zatwierdzi";
    private static final String PRINT_OK_TEXT = "poprawny";

    private static final String AGAIN = "menu-jeszcze-raz";
    private static final String FORM = "protokol";
    private static final String MISSING = "brak-pliku";
    private static final String DONE = "koniec";

    /** Plik protokołu z naszym znacznikiem w miejscu stacji. */
    private static final Pattern FILE_NAME = Pattern.compile(
            "^PROTO([1-6])_(\\d{8})_(\\d{6})_(" + ProtoFile.STATION_PREFIX + "[A-Z0-9]{6})_([A-Za-z0-9]{1,40})\\.Traite0$");

    /** Protokół z pliku: rodzaj, znacznik i nazwa pliku. */
    public record File(ProtocolKind kind, String station, String fileName) {
    }

    private ProtocolMacro() {
    }

    /** Plik protokołu z nazwy albo {@code null}, gdy to nie nasz plik ze znacznikiem (np. protokół sprzed makra). */
    public static File file(String fileName) {
        Matcher match = FILE_NAME.matcher(fileName == null ? "" : fileName.strip());
        if (!match.matches()) {
            return null;
        }
        int number = Integer.parseInt(match.group(1));
        for (ProtocolKind kind : ProtocolKind.values()) {
            if (kind.number() == number) {
                return new File(kind, match.group(4), match.group(0));
            }
        }
        return null;
    }

    /**
     * {@code folder}: folder protokołów sklepu (tam zapisujemy plik); {@code copies}: liczba kopii wydruku, 0 = bez
     * wydruku (PDF tylko zamknięty).
     */
    public static String build(File file, String folder, LocalDate today, int copies) {
        if (copies < 0 || copies > MAX_COPIES) {
            throw new IllegalArgumentException("Liczba kopii od 0 do " + MAX_COPIES);
        }
        if (folder == null || folder.isBlank() || folder.contains("|")) {
            throw new IllegalArgumentException("Niedozwolony folder protokołów: " + folder);
        }
        String type = String.valueOf(file.kind().number());
        String day = String.format("%02d", today.getDayOfMonth());
        String month = String.format("%02d", today.getMonthValue());
        String year = String.format("%02d", today.getYear() % 100);
        String label = "protokół „" + file.kind().label() + "” " + file.station();
        String base = file.fileName().substring(0, file.fileName().length() - ".Traite0".length());

        List<String> out = new ArrayList<>();
        out.add("# Protokół „" + file.kind().label() + "” (typ " + type + ") z pliku " + file.fileName()
                + (copies > 0 ? ", wydruk: " + copies + " kop." : ", bez wydruku") + " (odtwarzacz od "
                + PLAYER_VERSION + ")");
        // RetiloDo bierze plik od agenta tylko wtedy, gdy pierwsze polecenie jest z jego listy (ASK, CLICK, SLEEP,
        // WEB…, WIN…, PDF…; Player.IsMacro); makro od FILEWAIT kasował bez słowa i agent zgłaszał „nie podjął makra”.
        out.add("SLEEP|100");
        // Plik musi być w folderze, zanim powstanie protokół (bez niego Mercalys miałby pusty protokół).
        out.add("FILEWAIT|" + folder.strip() + "|^" + base + "\\.traite[0-9]+$|" + FILE_TIMEOUT_MS
                + "|W folderze protokołów nie ma pliku " + file.fileName()
                + ". Protokołu w Mercalys nie utworzono.");
        out.addAll(List.of(
                ReportSaveMacro.OPEN_LINE,
                "WEBENSURE|" + WINDOW + "|" + PROTOCOL_MENU_ITEM + "|" + STOCK_TAB,
                "WEBCLICK|" + WINDOW + "|" + PROTOCOL_MENU_ITEM,
                // Panel otwarty nad ekranem (historia przenośnego) łyka pierwszy klik w menu i tylko się zamyka.
                "WEBIFSEEN|" + WINDOW + "|" + TYPE_FIELD + "|" + AGAIN + "|" + FIRST_CLICK_TIMEOUT_MS,
                "WEBGOTO|" + FORM,
                "LABEL|" + AGAIN,
                "WEBENSURE|" + WINDOW + "|" + PROTOCOL_MENU_ITEM + "|" + STOCK_TAB,
                "WEBCLICK|" + WINDOW + "|" + PROTOCOL_MENU_ITEM,
                "LABEL|" + FORM,
                "WEBWAIT|" + WINDOW + "|" + TYPE_FIELD + "||" + PAGE_TIMEOUT_MS,
                "WEBKEY|" + WINDOW + "|" + TYPE_FIELD + "|^a" + type + "{Enter}",
                "SLEEP|" + AFTER_CONFIRM_SLEEP_MS,
                "WEBKEY|" + WINDOW + "|" + DUE_DATE_FIELD + "|^a" + day + month + year + "{Tab}",
                "WEBVALUE|" + WINDOW + "|" + TYPE_FIELD + "|^0*" + type + "$",
                "WEBVALUE|" + WINDOW + "|" + DUE_DATE_FIELD + "|^" + day + "/?" + month + "/?(20)?" + year + "$",
                "WEBCLICK|" + WINDOW + "|" + APPROVE_BUTTON,
                "WEBWAIT|" + DIALOG + "|Oui|" + CREATE_TEXT + "|" + PAGE_TIMEOUT_MS,
                "WEBCLICK|" + DIALOG + "|Oui",
                "SLEEP|" + AFTER_CONFIRM_SLEEP_MS,
                // Szczegół protokołu (ve-e041): gdy nie otworzył się sam, klik w Szczegół.
                "WEBENSURE|" + WINDOW + "|" + PORTABLE_BUTTON + "|" + DETAIL_BUTTON,
                "WEBWAIT|" + WINDOW + "|" + PORTABLE_BUTTON + "||" + PAGE_TIMEOUT_MS,
                "WEBCLICK|" + WINDOW + "|" + PORTABLE_BUTTON,
                "WEBWAIT|" + WINDOW + "|" + HISTORY_BUTTON + "||" + PAGE_TIMEOUT_MS,
                "WEBCLICK|" + WINDOW + "|" + HISTORY_BUTTON,
                "WEBWAIT|" + WINDOW + "|" + HISTORY_GRID + "||" + PAGE_TIMEOUT_MS,
                "WEBROWBUTTON|" + WINDOW + "|" + HISTORY_GRID + "|i)(?<![A-Z0-9])" + file.station() + "(?![A-Z0-9])|"
                        + PROCESS + "|" + MISSING + "|" + label + "|" + NEXT_PAGE + "|" + HISTORY_PAGES + "|"
                        + PAGE_TIMEOUT_MS,
                "WEBWAIT|" + DIALOG + "|Oui|" + PROCESS_TEXT + "|" + PAGE_TIMEOUT_MS,
                "WEBCLICK|" + DIALOG + "|Oui",
                // „Brak błędów”: inny komunikat (błędne pozycje) zatrzymuje makro przed Zakończ.
                "WEBWAIT|" + DIALOG + "|" + CLOSE_ALERT + "|" + NO_ERRORS_TEXT + "|" + WORK_TIMEOUT_MS,
                "WEBCLICK|" + DIALOG + "|" + CLOSE_ALERT,
                "SLEEP|" + AFTER_CONFIRM_SLEEP_MS,
                "WEBWAIT|" + WINDOW + "|" + CLOSE_BUTTON + "||" + PAGE_TIMEOUT_MS));
        if (copies > 0) {
            // PDF-y otwarte wcześniej zamykają się przed Zakończ, żeby nie poszły do drukarki razem z protokołem.
            out.add("WINCLOSEALL|" + PDF_WINDOW + "|0");
        }
        out.addAll(List.of(
                "WEBCLICK|" + WINDOW + "|" + CLOSE_BUTTON,
                "WEBWAIT|" + DIALOG + "|Oui|" + CLOSE_TEXT + "|" + PAGE_TIMEOUT_MS,
                "WEBCLICK|" + DIALOG + "|Oui",
                copies > 0 ? "PDFPRINTALL|" + PDF_WINDOW + "|" + PDF_TIMEOUT_MS + "|" + copies
                        : "WINCLOSEALL|" + PDF_WINDOW + "|" + PDF_TIMEOUT_MS,
                "WEBWAIT|" + DIALOG + "|Oui|" + PRINT_OK_TEXT + "|" + PAGE_TIMEOUT_MS,
                "WEBCLICK|" + DIALOG + "|Oui",
                "WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW,
                "WEBGOTO|" + DONE,
                "LABEL|" + MISSING,
                "STOP|W historii przenośnego nie ma pliku " + file.fileName() + " (Stacja " + file.station()
                        + "). Protokół w Mercalys jest już utworzony bez pozycji: wczytaj plik ręcznie (Przenośny →"
                        + " Historia) albo usuń protokół.",
                "LABEL|" + DONE));
        return String.join("\r\n", out) + "\r\n";
    }
}
