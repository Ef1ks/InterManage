package com.intermanage.backend.dataentry.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Makro korekty bonu składane przez serwer (agent sklepu wykonuje tylko makra z serwera): te same polecenia co
 * {@code buildCorrectionMacro} w {@code correction-macro.ts} i ekrany z {@code mercalys-macro.ts}
 * ({@code CORRECTION_SCREEN}); zmiana ekranów Mercalys = zmiana w obu miejscach.
 *
 * <p>Nowy protokół (typ 7, 8 albo 9) z dzisiejszym terminem płatności, dla każdej pozycji numer bonu, kod artykułu,
 * ilość i cena, potem Zakończ. Bon starszy niż {@link #RETURN_AFTER_MONTHS} miesięcy idzie protokołem typu 10 (zwrot
 * do dostawcy): z numerem dostawcy, a pozycje bez numeru bonu, tylko kod, zwracana ilość i cena. Bez {@code ASK} przed
 * zakończeniem: makro z komputera sklepu zatwierdził zlecający na stronie albo automat (przy komputerze nikt by okna
 * nie zamknął). Z {@code print} PDF korekty idzie do drukarki domyślnej, a bez niego jest tylko zamykany.
 */
public final class CorrectionMacro {

    private static final String WINDOW = "Mercalys";
    private static final String PROGRAM_WINDOW = ReportSaveMacro.PROGRAM_WINDOW;
    private static final String PDF_WINDOW = "ahk_class AcrobatSDIWindow";
    private static final String DIALOG = "Les Mousquetaires";
    private static final int PAGE_TIMEOUT_MS = 30000;
    private static final int PDF_TIMEOUT_MS = 20000;
    private static final int AFTER_CONFIRM_SLEEP_MS = 1500;
    /** Pierwsze okno po Zakończ znika, a drugie pojawia się razem z PDF-em. */
    private static final int BETWEEN_CLOSE_DIALOGS_MS = 2000;

    private static final String STOCK_TAB = "mnTp_STOCK";
    private static final String PROTOCOL_MENU_ITEM = "mnTv_VENTE_ve-e040_GestionProtocole";
    private static final String TYPE_FIELD = "lstZ2_TypeProtocole_TxtBox";
    private static final String SUPPLIER_FIELD = "lstZ8_Fournisseur_TxtBox";
    private static final String DUE_DATE_FIELD = "txdZ6_DateEcheance_TxtBox";
    private static final String APPROVE_BUTTON = "btnB4_Valider_LnkBouton";
    private static final String CREATE_TEXT = "Utworzy";
    private static final String DETAIL_BUTTON = "btnB3_Detail_LnkBouton";
    private static final String BON_FIELD = "txtZ19_NumBL_TxtBox";
    private static final String CODE_FIELD = "txtZ6_CodeArticle_TxtBox";
    private static final String QUANTITY_FIELD = "txnZ9_Quantite_TxtBox";
    private static final String PRICE_FIELD = "txpZ16_PAUnitaireHT_TxtBox";
    private static final String CLOSE_BUTTON = "btnB3_Cloturer_LnkBouton";
    private static final String CLOSE_TEXT = "zatwierdzi";
    private static final String LOSS_WINDOW = "okno dialogowe strony";
    private static final String LOSS_TEXT = "Minimalna cena;ze strat";

    /** Czasy jak w {@code CORRECTION_MACRO_CONFIG}. */
    private static final int AFTER_BON = 800;
    private static final int AFTER_BON_SKIP = 400;
    private static final int LOAD = 20000;
    private static final int AFTER_EAN = 800;
    private static final int AFTER_QUANTITY = 300;
    private static final int LOSS_DIALOG = 200;
    private static final int AFTER_PRICE = 1000;

    /** Wartość różna od zera (0,000, 0,00 i puste pole to wiersz bez wczytanego artykułu). */
    private static final String NON_ZERO = "^(?!-?0*(,0*)?$)-?[0-9 \\x{A0}]+(,[0-9]+)?$";
    private static final String ZERO_OR_EMPTY = "^0*(,0*)?$";

    /** Linia makra, na której stanął odtwarzacz. */
    private static final Pattern STOPPED = Pattern.compile("Makro zatrzymane na linii \\d+:\\s*\\n([^\\r\\n]+)");

    private static final Pattern BON = Pattern.compile("[0-9A-Za-z/.\\-]{1,30}");
    private static final Pattern CODE = Pattern.compile("\\d{8,14}");
    private static final Pattern SUPPLIER = Pattern.compile("\\d{1,8}");
    private static final BigDecimal MAX = new BigDecimal("1000000");

    /** Zwrot do dostawcy bez numeru bonu: korekta bonu starszego niż {@link #RETURN_AFTER_MONTHS} miesięcy. */
    public static final String RETURN_TYPE = "10";
    /** Bonu starszego niż półtora roku Mercalys nie koryguje protokołem 8 ani 9. */
    public static final int RETURN_AFTER_MONTHS = 18;

    public static final Set<String> PROTOCOL_TYPES = Set.of("7", "8", "9", RETURN_TYPE);

    /** Odtwarzacz z poleceniami WEBVALUE, WEBDIALOG i PDFPRINTALL. */
    public static final int PLAYER_MINOR = 67;

    /**
     * Pozycja makra: bon, na którym jest artykuł, kod (ITM8 z bonu na 13 cyfrach, a bez niego EAN), ilość i cena po
     * korekcie. {@code waitForPrice}: czekać po kodzie, aż Mercalys wpisze cenę z bonu (artykuł z bonu z ceną różną od
     * zera), inaczej zwykła przerwa.
     */
    public record Item(String bonNumber, String code, BigDecimal quantity, BigDecimal price, boolean waitForPrice) {
    }

    private CorrectionMacro() {
    }

    /** Powód, dla którego pozycji nie da się wpisać, albo {@code null}. */
    public static String problem(Item item) {
        if (item.bonNumber() == null || !BON.matcher(item.bonNumber()).matches()) {
            return "Niedozwolony numer bonu: " + item.bonNumber();
        }
        if (item.code() == null || !CODE.matcher(item.code()).matches()) {
            return "Niedozwolony kod artykułu: " + item.code();
        }
        if (item.quantity() == null || item.quantity().signum() < 0 || item.quantity().compareTo(MAX) >= 0) {
            return "Niedozwolona ilość przy " + item.code();
        }
        if (item.price() == null || item.price().signum() < 0 || item.price().compareTo(MAX) >= 0) {
            return "Niedozwolona cena przy " + item.code();
        }
        return null;
    }

    /** Bon z tą datą koryguje się protokołem typu 10 (zwrot do dostawcy bez numeru bonu). */
    public static boolean isReturnBon(LocalDate bonDate, LocalDate today) {
        return bonDate != null && bonDate.isBefore(today.minusMonths(RETURN_AFTER_MONTHS));
    }

    /** Powód, dla którego numeru dostawcy nie da się wpisać, albo {@code null}. */
    public static String supplierProblem(String supplierCode) {
        return supplierCode != null && SUPPLIER.matcher(supplierCode).matches() ? null
                : "Niedozwolony numer dostawcy: " + supplierCode;
    }

    public static String build(List<Item> items, LocalDate today, String protocolType, boolean print) {
        return build(items, today, protocolType, null, print);
    }

    /** {@code supplierCode}: dostawca protokołu typu 10, przy innych typach pomijany. */
    public static String build(List<Item> items, LocalDate today, String protocolType, String supplierCode,
            boolean print) {
        if (items.isEmpty()) {
            throw new IllegalArgumentException("Korekta bez pozycji");
        }
        if (!PROTOCOL_TYPES.contains(protocolType)) {
            throw new IllegalArgumentException("Niedozwolony typ protokołu: " + protocolType);
        }
        boolean returned = RETURN_TYPE.equals(protocolType);
        if (returned && supplierProblem(supplierCode) != null) {
            throw new IllegalArgumentException(supplierProblem(supplierCode));
        }
        for (Item item : items) {
            String problem = problem(item);
            if (problem != null) {
                throw new IllegalArgumentException(problem);
            }
        }
        Set<String> bons = new LinkedHashSet<>();
        items.forEach(item -> bons.add(item.bonNumber()));
        String bonNumbers = String.join(", ", bons);

        List<String> out = new ArrayList<>();
        out.add((returned ? "# Zwrot do dostawcy " + supplierCode + " z bonu " : "# Korekta bonu ") + bonNumbers
                + ": " + items.size() + " poz.");
        out.addAll(startLines(today, protocolType, returned ? supplierCode : null));
        for (Item item : items) {
            String quantityText = quantityText(item.quantity());
            String priceText = priceText(item.price());
            out.add("# " + (item.code().length() == 13 && item.code().startsWith("0") ? "ITM8 " : "Kod ")
                    + item.code() + ", bon " + item.bonNumber());
            if (!returned) {
                out.add("WEBKEY|" + WINDOW + "|" + BON_FIELD + "|^a" + item.bonNumber() + "{Enter}");
                out.add("SLEEP|" + AFTER_BON);
                out.add("KEY|{Enter}");
                out.add("SLEEP|" + AFTER_BON_SKIP);
            }
            out.add("WEBVALUE|" + WINDOW + "|" + PRICE_FIELD + "|" + ZERO_OR_EMPTY + "|" + LOAD);
            out.add("WEBKEY|" + WINDOW + "|" + CODE_FIELD + "|^a" + item.code() + "{Enter}");
            // Bez bonu Mercalys nie ma skąd wpisać ceny, więc zwrot nie czeka na nią.
            out.add(item.waitForPrice() && !returned
                    ? "WEBVALUE|" + WINDOW + "|" + PRICE_FIELD + "|" + NON_ZERO + "|" + LOAD
                    : "SLEEP|" + AFTER_EAN);
            out.add("WEBKEY|" + WINDOW + "|" + QUANTITY_FIELD + "|^a" + quantityText + "{Enter}");
            out.add("SLEEP|" + AFTER_QUANTITY);
            out.add("WEBVALUE|" + WINDOW + "|" + QUANTITY_FIELD + "|" + numberPattern(item.quantity(), 3) + "|"
                    + LOAD);
            out.add("WEBKEY|" + WINDOW + "|" + PRICE_FIELD + "|^a" + priceText);
            out.add("WEBVALUE|" + WINDOW + "|" + PRICE_FIELD + "|^" + priceText + "$|" + LOAD);
            out.add("KEY|{Enter}");
            // Przerwa w dwóch częściach: spóźnione pytanie o stratę zamyka się w połowie, bez wydłużania makra.
            out.add(lossLine(LOSS_DIALOG));
            out.add("SLEEP|" + AFTER_PRICE / 2);
            out.add(lossLine(0));
            out.add("SLEEP|" + AFTER_PRICE / 2);
        }
        if (print) {
            // PDF-y otwarte wcześniej zamykają się przed Zakończ, żeby nie poszły do drukarki razem z korektą.
            out.add("WINCLOSEALL|" + PDF_WINDOW + "|0");
        }
        out.addAll(List.of(
                "WEBCLICK|" + WINDOW + "|" + CLOSE_BUTTON,
                "WEBWAIT|" + DIALOG + "|Oui|" + CLOSE_TEXT + "|" + PAGE_TIMEOUT_MS,
                "WEBCLICK|" + DIALOG + "|Oui",
                "SLEEP|" + BETWEEN_CLOSE_DIALOGS_MS,
                "WEBWAIT|" + DIALOG + "|Oui||" + PAGE_TIMEOUT_MS,
                "WEBCLICK|" + DIALOG + "|Oui",
                "WINMIN|" + PROGRAM_WINDOW,
                (print ? "PDFPRINTALL" : "WINCLOSEALL") + "|" + PDF_WINDOW + "|" + PDF_TIMEOUT_MS));
        return String.join("\r\n", out) + "\r\n";
    }

    /**
     * Czy makro, które stanęło, mogło już zakończyć protokół: ponowione wpisałoby korektę drugi raz. Linię błędu
     * porównujemy z makrem bez okna (odtwarzacz wstawia w nie numer okna); nieznana linia = mogło.
     */
    public static boolean mayBeClosed(String macro, String resultMessage) {
        Matcher stopped = STOPPED.matcher(resultMessage == null ? "" : resultMessage);
        if (macro == null || !stopped.find()) {
            return true;
        }
        String line = stopped.group(1).strip();
        if (line.startsWith("WINOPEN|")) {
            return false;
        }
        List<String> lines = macro.lines().map(CorrectionMacro::withoutWindow).toList();
        int close = lines.indexOf(withoutWindow("WEBCLICK|" + WINDOW + "|" + CLOSE_BUTTON));
        int last = lines.lastIndexOf(withoutWindow(line));
        return close < 0 || last < 0 || last >= close;
    }

    private static String withoutWindow(String line) {
        String[] parts = line.strip().split("\\|", 3);
        return parts.length < 3 ? line.strip() : parts[0] + "||" + parts[2];
    }

    /** Makro nieudanej korekty od początku, z dzisiejszym terminem płatności. */
    public static String again(String macro, LocalDate today) {
        String[] day = String.format("%02d %02d %02d", today.getDayOfMonth(), today.getMonthValue(),
                today.getYear() % 100).split(" ");
        return macro.lines().map(line -> {
            if (line.startsWith("WEBKEY|" + WINDOW + "|" + DUE_DATE_FIELD + "|")) {
                return dueDateKeys(day[0], day[1], day[2]);
            }
            return line.startsWith("WEBVALUE|" + WINDOW + "|" + DUE_DATE_FIELD + "|")
                    ? dueDateCheck(day[0], day[1], day[2]) : line;
        }).collect(Collectors.joining("\r\n")) + "\r\n";
    }

    private static String dueDateKeys(String day, String month, String year) {
        return "WEBKEY|" + WINDOW + "|" + DUE_DATE_FIELD + "|^a" + day + month + year + "{Tab}";
    }

    private static String dueDateCheck(String day, String month, String year) {
        return "WEBVALUE|" + WINDOW + "|" + DUE_DATE_FIELD + "|^" + day + "/?" + month + "/?(20)?" + year + "$";
    }

    /** {@code supplierCode}: numer dostawcy protokołu (typ 10), {@code null} bez dostawcy. */
    private static List<String> startLines(LocalDate today, String type, String supplierCode) {
        String day = String.format("%02d", today.getDayOfMonth());
        String month = String.format("%02d", today.getMonthValue());
        String year = String.format("%02d", today.getYear() % 100);
        List<String> out = new ArrayList<>(List.of(
                ReportSaveMacro.OPEN_LINE,
                "WEBENSURE|" + WINDOW + "|" + PROTOCOL_MENU_ITEM + "|" + STOCK_TAB,
                "WEBCLICK|" + WINDOW + "|" + PROTOCOL_MENU_ITEM,
                "WEBWAIT|" + WINDOW + "|" + TYPE_FIELD + "||" + PAGE_TIMEOUT_MS,
                "WEBKEY|" + WINDOW + "|" + TYPE_FIELD + "|^a" + type + "{Enter}",
                "SLEEP|" + AFTER_CONFIRM_SLEEP_MS));
        if (supplierCode != null) {
            out.add("WEBKEY|" + WINDOW + "|" + SUPPLIER_FIELD + "|^a" + supplierCode + "{Enter}");
            out.add("SLEEP|" + AFTER_CONFIRM_SLEEP_MS);
        }
        out.add(dueDateKeys(day, month, year));
        out.add("WEBVALUE|" + WINDOW + "|" + TYPE_FIELD + "|^0*" + type + "$");
        if (supplierCode != null) {
            out.add("WEBVALUE|" + WINDOW + "|" + SUPPLIER_FIELD + "|^0*" + supplierCode.replaceFirst("^0+", "")
                    + "$");
        }
        out.addAll(List.of(
                dueDateCheck(day, month, year),
                "WEBCLICK|" + WINDOW + "|" + APPROVE_BUTTON,
                "WEBWAIT|" + DIALOG + "|Oui|" + CREATE_TEXT + "|" + PAGE_TIMEOUT_MS,
                "WEBCLICK|" + DIALOG + "|Oui",
                "SLEEP|" + AFTER_CONFIRM_SLEEP_MS,
                "WEBENSURE|" + WINDOW + "|" + BON_FIELD + "|" + DETAIL_BUTTON));
        return out;
    }

    private static String lossLine(int timeoutMs) {
        return "WEBDIALOG|" + LOSS_WINDOW + "|" + LOSS_TEXT + "|Oui|" + timeoutMs;
    }

    /** Ilość do programu sklepu: do 3 miejsc, z przecinkiem (1,5, a nie 1,500). */
    static String quantityText(BigDecimal value) {
        BigDecimal rounded = value.setScale(3, RoundingMode.HALF_UP).stripTrailingZeros();
        return (rounded.signum() == 0 ? "0" : rounded.toPlainString()).replace('.', ',');
    }

    static String priceText(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
    }

    /**
     * Wzorzec liczby z Mercalys: pole po wyjściu dopisuje zera (4 → 4,000, 1,5 → 1,500), a tysiące bywają rozdzielone
     * spacją.
     */
    static String numberPattern(BigDecimal value, int digits) {
        String fixed = value.setScale(digits, RoundingMode.HALF_UP).toPlainString();
        String[] parts = fixed.split("\\.");
        String whole = parts[0];
        String fraction = parts.length > 1 ? parts[1] : "";
        String sign = whole.startsWith("-") ? "-" : "";
        String integer = String.join("[ \\x{A0}]?", whole.replace("-", "").split(""));
        String decimals = fraction.replaceAll("0+$", "");
        return decimals.isEmpty()
                ? "^" + sign + integer + "(,0{0," + digits + "})?$"
                : "^" + sign + integer + "," + decimals + "0{0," + (digits - decimals.length()) + "}$";
    }
}
