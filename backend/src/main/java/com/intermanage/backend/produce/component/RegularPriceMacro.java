package com.intermanage.backend.produce.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Cena zwykła artykułów w trwającej promocji, składana przez serwer: plik zmiany cen ich nie obejmuje, więc taryfa
 * sprzedaży na karcie artykułu, te same kroki co {@code buildPromoPriceMacro} we froncie (Wprowadzanie danych). Dla
 * każdego artykułu: Karta Artykułu, EAN i Enter (sprawdzenie ITM8), Taryfy Sprzed., data początku = dziś, bez
 * zaznaczania Promo i bez daty końca, stawka VAT, cena, sprawdzenie pól, Zatwierdź, Tak, Powrót, ZER. Na końcu chowa
 * Mercalys.
 */
public final class RegularPriceMacro {

    private static final String WINDOW = "Mercalys";
    private static final String DIALOG = "Les Mousquetaires";
    private static final int PAGE_TIMEOUT_MS = 30000;
    /** Pytanie o stratę pojawia się po wyjściu z pola ceny; przy cenie powyżej minimalnej go nie ma. */
    private static final int OPTIONAL_DIALOG_MS = 3000;
    /** Po potwierdzeniu strona się przeładowuje, a klik w starą stronę by przepadł. */
    private static final int AFTER_CONFIRM_MS = 1500;

    private static final String ARTICLE_TAB = "mnTp_ARTICLE";
    private static final String ARTICLE_MENU = "mnTv_ARTICLE_ar-e001_FicheArticle";
    private static final String EAN_FIELD = "txtZ4_CodeEAN_TxtBox";
    private static final String ITM8_FIELD = "txtZ1_CodeITM_TxtBox";
    /** „Taryfy Sprzed.”: link pojawia się dopiero po wczytaniu artykułu. */
    private static final String SALES_TARIFFS = "BanniereTarifVente_LnkAviso";
    private static final String DATE_FROM = "txdZ3_DateDebut_TxtBox";
    private static final String PROMO_CHECKBOX = "chkZ4_Promo_CheckBox1";
    private static final String PRICE_FIELD = "txmZ20_PdvPrixVente_TxtBox";
    /** Kod stawki VAT ({@link #vatCode}: 1 = 23%, 2 = 8%, 6 = 5%). */
    private static final String VAT_FIELD = "lstZ5_TVA_TxtBox";
    private static final String APPROVE = "btnB4_Valider_LnkBouton";
    /** Tak przy „Utworzyć zapis ?” i przy pytaniu o zachowanie wpisu, gdy taryfa z tą datą już jest. */
    private static final String CONFIRM_TEXT = "Utworzy;zachowa";
    private static final String BACK = "btnB1_Retour_LnkBouton";
    private static final String RESET = "btnB2_RAZ_LnkBouton";
    /** Sprzedaż ze stratą i inna stawka promocyjna tego dnia: oba pytania z Tak, jak w makrze z przeglądarki. */
    private static final String OPTIONAL_QUESTIONS = "Minimalna cena;ze strat;stawki promocyjnej";

    /** Artykuł (EAN z kartoteki, ITM8 do sprawdzenia karty), nowa cena i kod stawki VAT w Mercalys (może być pusty). */
    public record Item(String ean, String itm8, BigDecimal price, String vatCode) {
    }

    private RegularPriceMacro() {
    }

    public static String build(List<Item> items, LocalDate today) {
        List<String> out = new ArrayList<>(List.of(
                "# Ceny zwykłe artykułów w promocji: " + items.size(),
                ReportSaveMacro.OPEN_LINE,
                web("WEBENSURE", ARTICLE_MENU, ARTICLE_TAB),
                web("WEBCLICK", ARTICLE_MENU)));
        String from = mercalysDate(today);
        String fromPattern = datePattern(today);
        for (int index = 0; index < items.size(); index++) {
            Item item = items.get(index);
            String price = item.price().setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
            out.add("# " + (index + 1) + "/" + items.size() + ": EAN " + item.ean());
            out.add(web("WEBWAIT", EAN_FIELD, "", PAGE_TIMEOUT_MS));
            out.add(web("WEBKEY", EAN_FIELD, "^a" + item.ean() + "{Enter}"));
            out.add(web("WEBVALUE", ITM8_FIELD, "^0*" + item.itm8().replaceFirst("^0+", "") + "$", PAGE_TIMEOUT_MS));
            out.add(web("WEBCLICK", SALES_TARIFFS));
            out.add(web("WEBWAIT", DATE_FROM, "", PAGE_TIMEOUT_MS));
            out.add(web("WEBKEY", DATE_FROM, "^a" + from + "{Tab}"));
            if (item.vatCode() != null) {
                out.add(web("WEBKEY", VAT_FIELD, "^a" + item.vatCode() + "{Tab}"));
            }
            out.add(web("WEBKEY", PRICE_FIELD, "^a" + price + "{Tab}"));
            out.add("WEBDIALOG|" + DIALOG + "|" + OPTIONAL_QUESTIONS + "|Oui|" + OPTIONAL_DIALOG_MS);
            out.add("WEBDIALOG|" + DIALOG + "|" + OPTIONAL_QUESTIONS + "|Oui|" + OPTIONAL_DIALOG_MS);
            out.add(web("WEBVALUE", DATE_FROM, fromPattern));
            out.add(web("WEBVALUE", PROMO_CHECKBOX, "^nie$"));
            if (item.vatCode() != null) {
                out.add(web("WEBVALUE", VAT_FIELD, "^" + item.vatCode() + "$"));
            }
            out.add(web("WEBVALUE", PRICE_FIELD, "^" + price + "$"));
            out.add(web("WEBCLICK", APPROVE));
            out.add("WEBDIALOG|" + DIALOG + "|" + OPTIONAL_QUESTIONS + "|Oui|" + OPTIONAL_DIALOG_MS);
            out.add("WEBDIALOG|" + DIALOG + "|" + OPTIONAL_QUESTIONS + "|Oui|" + OPTIONAL_DIALOG_MS);
            out.add("WEBWAIT|" + DIALOG + "|Oui|" + CONFIRM_TEXT + "|" + PAGE_TIMEOUT_MS);
            out.add("WEBCLICK|" + DIALOG + "|Oui");
            out.add("SLEEP|" + AFTER_CONFIRM_MS);
            out.add(web("WEBCLICK", BACK));
            out.add(web("WEBWAIT", RESET, "", PAGE_TIMEOUT_MS));
            out.add(web("WEBCLICK", RESET));
            out.add(web("WEBVALUE", EAN_FIELD, "^$", PAGE_TIMEOUT_MS));
        }
        out.add("WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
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
