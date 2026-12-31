package com.intermanage.backend.produce.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.intermanage.backend.agent.component.ArticleCard;
import com.intermanage.backend.agent.component.PendingLabelsMacro;
import com.intermanage.backend.importguide.component.ReportSaveMacro;
import com.intermanage.backend.product.component.PendingProduct;

/**
 * Cena zwykła artykułów w trwającej promocji, składana przez serwer: plik zmiany cen ich nie obejmuje, więc taryfa
 * sprzedaży na karcie artykułu, te same kroki co {@code buildPromoPriceMacro} we froncie (Wprowadzanie danych). Dla
 * każdego artykułu: Karta Artykułu, EAN i Enter (sprawdzenie ITM8), Taryfy Sprzed., data początku = dziś, bez
 * zaznaczania Promo i bez daty końca, stawka VAT, cena, sprawdzenie pól, Zatwierdź, Tak, Powrót, ZER. Na końcu wysyła
 * ceny na kasy ({@link PendingLabelsMacro#TILLS_LINE}) i chowa Mercalys. {@link #markdown} to ta sama taryfa z okresem
 * (Promo i data końca), jak {@code buildMarkdownMacro} we froncie (przecena z karty artykułu).
 */
public final class RegularPriceMacro {

    private static final String WINDOW = "Mercalys";
    private static final String DIALOG = "Les Mousquetaires";
    private static final int PAGE_TIMEOUT_MS = 30000;
    /** Pytanie o stratę pojawia się po wyjściu z pola ceny; przy cenie powyżej minimalnej go nie ma. */
    private static final int OPTIONAL_DIALOG_MS = 3000;
    /** Po potwierdzeniu strona się przeładowuje, a klik w starą stronę by przepadł. */
    private static final int AFTER_CONFIRM_MS = 1500;

    private static final String EAN_FIELD = "txtZ4_CodeEAN_TxtBox";
    private static final String ITM8_FIELD = "txtZ1_CodeITM_TxtBox";
    /** „Taryfy Sprzed.”: link pojawia się dopiero po wczytaniu artykułu. */
    private static final String SALES_TARIFFS = "BanniereTarifVente_LnkAviso";
    private static final String DATE_FROM = "txdZ3_DateDebut_TxtBox";
    private static final String PROMO_CHECKBOX = "chkZ4_Promo_CheckBox1";
    private static final String DATE_TO = "txdZ11_DateFin_TxtBox";
    /** Po dacie początku Mercalys wczytuje taryfę z tego dnia (jak w makrze z przeglądarki). */
    private static final int AFTER_DATE_FROM_MS = 1000;
    /** Najdłuższe czekanie na przeładowanie po dacie początku; bez przeładowania makro idzie dalej po tym czasie. */
    private static final int DATE_RELOAD_MS = 5000;
    /**
     * Zaznaczenie Promo przeładowuje stronę i stawia kursor w kodzie operacji: data końca wpisana wcześniej trafiała
     * właśnie tam.
     */
    private static final int AFTER_PROMO_MS = 2000;
    /** Najdłuższe czekanie na przeładowanie po Promo w nowym oknie Mercalys. */
    private static final int PROMO_RELOAD_MS = 5000;
    /** Linia tylko dla nowego okna Mercalys (RetiloDo od 1.37); dla starszych odtwarzaczy to komentarz. */
    private static final String NEW_WINDOW = "#NEW|";
    private static final int AFTER_VAT_MS = 1000;
    private static final String VAT_READY = "VAT_WPISANY";
    private static final String VAT_LOST = "VAT_PONOWNIE";
    private static final String PRICE_FIELD = "txmZ20_PdvPrixVente_TxtBox";
    /** Kod stawki VAT ({@link #vatCode}: 1 = 23%, 2 = 8%, 6 = 5%). */
    private static final String VAT_FIELD = "lstZ5_TVA_TxtBox";
    private static final String APPROVE = "btnB4_Valider_LnkBouton";
    /** Tak przy „Utworzyć zapis ?” i przy pytaniu o zachowanie wpisu, gdy taryfa z tą datą już jest. */
    private static final String CONFIRM_TEXT = "Utworzy;zachowa";
    /** Najdłuższe czekanie na wyczyszczony formularz, gdy Mercalys zapisuje bez pytania. */
    private static final int SAVED_MS = 3000;
    private static final String NO_QUESTION = "BEZ_PYTANIA";
    private static final String LATE_QUESTION = "PYTANIE_POZNIEJ";
    private static final String SAVED = "TARYFA_ZAPISANA";
    private static final String BACK = "btnB1_Retour_LnkBouton";
    private static final String RESET = "btnB2_RAZ_LnkBouton";
    /** Sprzedaż ze stratą i inna stawka promocyjna tego dnia: oba pytania z Tak, jak w makrze z przeglądarki. */
    private static final String OPTIONAL_QUESTIONS = "Minimalna cena;ze strat;stawki promocyjnej";

    /**
     * Artykuł (EAN z kartoteki, ITM8 do sprawdzenia karty), nowa cena i kod stawki VAT w Mercalys (może być pusty).
     * {@code byItm8}: karta otwiera się po ITM8, a nie po EAN-ie (zmiana ceny z asystenta).
     */
    public record Item(String ean, String itm8, BigDecimal price, String vatCode, boolean byItm8) {

        public Item(String ean, String itm8, BigDecimal price, String vatCode) {
            this(ean, itm8, price, vatCode, false);
        }
    }

    private RegularPriceMacro() {
    }

    public static String build(List<Item> items, LocalDate today) {
        List<String> out = new ArrayList<>(List.of(
                "# Ceny zwykłe artykułów w promocji: " + items.size(),
                ReportSaveMacro.OPEN_LINE));
        out.addAll(ArticleCard.openEmpty());
        for (int index = 0; index < items.size(); index++) {
            Item item = items.get(index);
            out.add("# " + (index + 1) + "/" + items.size() + ": EAN " + item.ean());
            tariff(out, item, today);
        }
        out.add(PendingLabelsMacro.TILLS_LINE);
        out.add("WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
    }

    /** Taryfa jednego artykułu od {@code today} bez Promo: z pustej Karty Artykułu i z powrotem do pustej. */
    public static void tariff(List<String> out, Item item, LocalDate today) {
        tariff(out, item.ean(), item.itm8(), item.price(), today, null, item.vatCode(), item.byItm8());
    }

    /** Kod stawki VAT w Mercalys z procentu (jak {@code mercalysVatCode} we froncie); inny procent = brak. */
    public static String vatCode(BigDecimal percent) {
        if (percent == null) {
            return null;
        }
        return switch (percent.stripTrailingZeros().toPlainString()) {
            case "23" -> "1";
            case "8" -> "2";
            case "5" -> "6";
            default -> null;
        };
    }

    /**
     * Przecena jednego artykułu zlecona na komputer sklepu: taryfa od {@code from} do {@code to} z zaznaczonym Promo,
     * cena, potem wydruk oczekujących etykiet i ceny na kasy. {@code vatCode}: kod stawki artykułu, wpisywany w nowym oknie Mercalys, gdy taryfa nie ma
     * VAT-u (może być pusty).
     */
    public static String markdown(String ean, String itm8, BigDecimal price, LocalDate from, LocalDate to,
            String vatCode) {
        List<String> out = new ArrayList<>(List.of(
                "# Przecena " + ean,
                ReportSaveMacro.OPEN_LINE));
        out.addAll(ArticleCard.openEmpty());
        tariff(out, ean, itm8, price, from, to, vatCode, false);
        out.add(PendingLabelsMacro.LABELS_LINE);
        out.add(PendingLabelsMacro.TILLS_LINE);
        out.add("WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
    }

    /**
     * Taryfa sprzedaży jednego artykułu na karcie (jak {@code salesTariffLines} we froncie): EAN, sprawdzenie ITM8,
     * Taryfy Sprzed., data początku, przy {@code to} Promo i data końca, VAT (przy {@code to} tylko w nowym oknie, gdy
     * go brakuje, i przed Promo), cena, sprawdzenie pól, Zatwierdź, Tak,
     * Powrót, ZER.
     */
    private static void tariff(List<String> out, String ean, String itm8, BigDecimal amount, LocalDate from,
            LocalDate to, String vatCode, boolean byItm8) {
        String price = amount.setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
        out.add(web("WEBWAIT", EAN_FIELD, "", PAGE_TIMEOUT_MS));
        boolean pending = PendingProduct.isPending(itm8, ean);
        if (byItm8 && !pending) {
            out.add(web("WEBKEY", ITM8_FIELD, "^a" + itm8.replaceFirst("^0+", "") + "{Enter}"));
        } else {
            out.add(web("WEBKEY", EAN_FIELD, "^a" + ean + "{Enter}"));
        }
        // Wpisany kod stoi w polu od razu: karta (wcześniej pusta) jest wczytana, gdy ma nazwę.
        out.add(web("WEBVALUE", ArticleCard.NAME, "\\S", PAGE_TIMEOUT_MS));
        if (pending) {
            // Artykuł sprzed raportu kartoteki: ITM8 nieznany, karta musi pokazać jego EAN.
            out.add(web("WEBVALUE", ITM8_FIELD, "^0*[1-9]\\d*$", PAGE_TIMEOUT_MS));
            out.add(web("WEBVALUE", EAN_FIELD, "^0*" + ean.replaceFirst("^0+", "") + "$", PAGE_TIMEOUT_MS));
        } else {
            out.add(web("WEBVALUE", ITM8_FIELD, "^0*" + itm8.replaceFirst("^0+", "") + "$", PAGE_TIMEOUT_MS));
        }
        out.add(web("WEBCLICK", SALES_TARIFFS));
        out.add(web("WEBWAIT", DATE_FROM, "", PAGE_TIMEOUT_MS));
        if (to == null) {
            out.add(web("WEBMARK", DATE_FROM));
        }
        out.add(web("WEBKEY", DATE_FROM, "^a" + mercalysDate(from) + "{Tab}"));
        if (to != null) {
            // Po dacie Mercalys wczytuje taryfę z tego dnia; zaznaczone już Promo ma zostać, nie być odkliknięte.
            out.add("SLEEP|" + AFTER_DATE_FROM_MS);
            out.add(web("WEBWAIT", PROMO_CHECKBOX, "", PAGE_TIMEOUT_MS));
            if (vatCode != null) {
                // Nowe okno: bez stawki VAT nie da się zaznaczyć Promo. Wpisana już stawka zostaje.
                out.add(NEW_WINDOW + web("WEBIFVALUE", VAT_FIELD, "^0*$", VAT_READY, 1000));
                out.add(NEW_WINDOW + web("WEBKEY", VAT_FIELD, "^a" + vatCode + "{Tab}"));
                out.add(NEW_WINDOW + "SLEEP|" + AFTER_VAT_MS);
                out.add(NEW_WINDOW + web("WEBVALUE", VAT_FIELD, "^0*" + vatCode + "$", PAGE_TIMEOUT_MS));
                out.add("LABEL|" + VAT_READY);
            }
            out.add(NEW_WINDOW + web("WEBMARK", PROMO_CHECKBOX));
            out.add(web("WEBCHECK", PROMO_CHECKBOX));
            out.add(NEW_WINDOW + web("WEBRELOAD", PROMO_CHECKBOX, PROMO_RELOAD_MS));
            out.add("SLEEP|" + AFTER_PROMO_MS);
            out.add(web("WEBWAIT", DATE_TO, "", PAGE_TIMEOUT_MS));
            out.add(web("WEBKEY", DATE_TO, "^a" + mercalysDate(to) + "{Tab}"));
        }
        if (to == null) {
            // Przeładowanie po dacie czyści pola: VAT wpisany przed nim wracał na 0 (29.12.2026).
            out.add(web("WEBRELOAD", DATE_FROM, DATE_RELOAD_MS));
            out.add("SLEEP|" + AFTER_DATE_FROM_MS);
            out.add(web("WEBWAIT", PRICE_FIELD, "", PAGE_TIMEOUT_MS));
            if (vatCode != null) {
                out.add(web("WEBKEY", VAT_FIELD, "^a" + vatCode + "{Tab}"));
                out.add("SLEEP|" + AFTER_VAT_MS);
                // Drugi raz tylko, gdy strona przeładowała się jeszcze później.
                out.add(web("WEBIFVALUE", VAT_FIELD, "^0*" + vatCode + "$", VAT_LOST, AFTER_VAT_MS));
                out.add(jump(VAT_READY));
                out.add("LABEL|" + VAT_LOST);
                out.add(web("WEBKEY", VAT_FIELD, "^a" + vatCode + "{Tab}"));
                out.add("SLEEP|" + AFTER_VAT_MS);
                out.add("LABEL|" + VAT_READY);
                out.add(web("WEBVALUE", VAT_FIELD, "^0*" + vatCode + "$"));
            }
        }
        out.add(web("WEBKEY", PRICE_FIELD, "^a" + price + "{Tab}"));
        out.add("WEBDIALOG|" + DIALOG + "|" + OPTIONAL_QUESTIONS + "|Oui|" + OPTIONAL_DIALOG_MS);
        out.add("WEBDIALOG|" + DIALOG + "|" + OPTIONAL_QUESTIONS + "|Oui|" + OPTIONAL_DIALOG_MS);
        out.add(web("WEBVALUE", DATE_FROM, datePattern(from)));
        if (to != null) {
            out.add(web("WEBVALUE", PROMO_CHECKBOX, "^tak$"));
            out.add(web("WEBVALUE", DATE_TO, datePattern(to)));
        } else {
            out.add(web("WEBVALUE", PROMO_CHECKBOX, "^nie$"));
        }
        if (to == null && vatCode != null) {
            out.add(web("WEBVALUE", VAT_FIELD, "^0*" + vatCode + "$"));
        }
        out.add(web("WEBVALUE", PRICE_FIELD, "^" + price + "$"));
        out.add(web("WEBCLICK", APPROVE));
        out.add("WEBDIALOG|" + DIALOG + "|" + OPTIONAL_QUESTIONS + "|Oui|" + OPTIONAL_DIALOG_MS);
        out.add("WEBDIALOG|" + DIALOG + "|" + OPTIONAL_QUESTIONS + "|Oui|" + OPTIONAL_DIALOG_MS);
        // Czasem Mercalys zapisuje taryfę bez „Utworzyć zapis ?” (31.12.2026): wiersz jest na liście, a data początku
        // pusta. Pytania nie ma i formularz nadal wypełniony = wolny Mercalys, więc zwykłe czekanie na pytanie.
        out.add("IFDIALOG|" + DIALOG + "|" + CONFIRM_TEXT + "|Oui|" + NO_QUESTION + "|0");
        out.add(jump(SAVED));
        out.add("LABEL|" + NO_QUESTION);
        out.add(web("WEBIFVALUE", DATE_FROM, "^$", LATE_QUESTION, SAVED_MS));
        out.add(jump(SAVED));
        out.add("LABEL|" + LATE_QUESTION);
        out.add("WEBWAIT|" + DIALOG + "|Oui|" + CONFIRM_TEXT + "|" + PAGE_TIMEOUT_MS);
        out.add("WEBCLICK|" + DIALOG + "|Oui");
        out.add("LABEL|" + SAVED);
        out.add("SLEEP|" + AFTER_CONFIRM_MS);
        out.add(web("WEBCLICK", BACK));
        out.add(web("WEBWAIT", RESET, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBCLICK", RESET));
        out.add(web("WEBVALUE", EAN_FIELD, "^$", PAGE_TIMEOUT_MS));
    }

    /** Bezwarunkowy przeskok: okna o takim numerze nigdy nie ma. */
    private static String jump(String label) {
        return "WEBIFSEEN|ahk_id 1|brak|" + label + "|0";
    }

    /** Mercalys przyjmuje daty jako DDMMRR. */
    static String mercalysDate(LocalDate date) {
        return String.format("%02d%02d%02d", date.getDayOfMonth(), date.getMonthValue(), date.getYear() % 100);
    }

    /** Po wyjściu z pola Mercalys może dopisać ukośniki i pełny rok. */
    static String datePattern(LocalDate date) {
        return String.format("^%02d/?%02d/?(20)?%02d$", date.getDayOfMonth(), date.getMonthValue(),
                date.getYear() % 100);
    }

    private static String web(String command, Object... args) {
        StringBuilder line = new StringBuilder(command).append('|').append(WINDOW);
        for (Object arg : args) {
            line.append('|').append(arg);
        }
        return line.toString();
    }
}
