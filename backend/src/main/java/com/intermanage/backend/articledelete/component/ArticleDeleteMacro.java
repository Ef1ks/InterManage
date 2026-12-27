package com.intermanage.backend.articledelete.component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.importguide.component.ReportSaveMacro;
import com.intermanage.backend.product.component.PendingProduct;

/**
 * Usunięcie artykułów w Mercalys (makro {@code ARTICLE_DELETE}): Karta Artykułu (ar-e001) po ITM8 z Enterem, „Usuń” na
 * dole, „Czy usunąć wpis?” = Tak, a potem karta musi być pusta. Po EAN-ie nie, bo kod bywa już przeniesiony na inny
 * artykuł (27.12.2026, 10023). Lokalne ITM8 wracają do obiegu, więc karta musi mieć też EAN albo nazwę artykułu.
 *
 * <p>Znamy tylko to jedno pytanie (skan 23.12.2026). Na każdym innym komunikacie makro staje i zostawia go otwartego, a
 * odtwarzacz (RetiloDo od 1.45) dopisuje jego treść do wyniku. Puszczone drugi raz nic nie psuje: pusta karta albo kod
 * tylko w historii Mercalys = artykułu już nie ma ({@link Outcome#ABSENT}).
 */
public final class ArticleDeleteMacro {

    private static final String WINDOW = "Mercalys";
    private static final String DIALOG = "Les Mousquetaires";
    /** Tylko okna komunikatów (z „Fermer”). */
    private static final String ALERT = "okno dialogowe strony";
    private static final String ARTICLE_TAB = "mnTp_ARTICLE";
    private static final String ARTICLE_MENU = "mnTv_ARTICLE_ar-e001_FicheArticle";
    private static final String CARD_EAN = "txtZ4_CodeEAN_TxtBox";
    private static final String CARD_ITM8 = "txtZ1_CodeITM_TxtBox";
    private static final String CARD_NAME = "txtZ6_Libelle_TxtBox";
    private static final String DELETE = "btnB4_Supprimer_LnkBouton";
    /** „…w historii Mercalysa odnalezione zostały informacje… Czy chcesz je odtworzyć?” */
    private static final String HISTORY_QUESTION = "historii";
    /** Drugi wariant na wypadek, gdyby okno podało polskie litery inaczej. */
    private static final String DELETE_QUESTION = "usunąć wpis;wpis?";
    private static final int PAGE_TIMEOUT_MS = 30_000;
    private static final int LOAD_TIMEOUT_MS = 15_000;
    /** Karta miała już czas się wczytać. */
    private static final int EMPTY_CARD_MS = 3_000;
    private static final int SAME_ARTICLE_MS = 1_000;
    private static final int AFTER_CONFIRM_MS = 1_500;
    private static final int DIALOG_MS = 1_500;
    private static final int ALERT_MS = 500;

    private static final String DELETED = "Usunięto ";
    private static final String ABSENT = "Nie było w Mercalys ";
    private static final Pattern ABSENT_LINE = Pattern.compile("^" + ABSENT + "(\\d+)$", Pattern.MULTILINE);

    public record Item(String itm8, String ean, String name) {
    }

    public enum Outcome {
        DELETED, ABSENT
    }

    private ArticleDeleteMacro() {
    }

    /** Jeden artykuł to jeden krok ({@link MacroSteps}). */
    public static String build(List<Item> items) {
        List<String> out = new ArrayList<>();
        out.add("# Usunięcie artykułów: " + items.size());
        out.add(ReportSaveMacro.OPEN_LINE);
        out.add(web("WEBENSURE", ARTICLE_MENU, ARTICLE_TAB));
        out.add(web("WEBCLICK", ARTICLE_MENU));
        out.add("SLEEP|" + AFTER_CONFIRM_MS);
        for (int index = 0; index < items.size(); index++) {
            out.addAll(steps(items.get(index), (index + 1) + "/" + items.size()));
        }
        out.add(MacroSteps.END);
        out.add("WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
    }

    private static List<String> steps(Item item, String number) {
        String card = key(item.itm8());
        String loaded = "karta-" + card;
        String noHistory = "bez-historii-" + card;
        String noAlert = "bez-komunikatu-" + card;
        String noQuestion = "bez-pytania-" + card;
        String confirmed = "potwierdzone-" + card;
        String absent = "nie-ma-" + card;
        String end = "koniec-" + card;
        String otherCode = "inny-kod-" + card;
        String otherArticle = "inny-artykul-" + card;
        String same = "ten-artykul-" + card;
        // Artykuł sprzed raportu kartoteki nie ma u nas ITM8: karta otwiera się po EAN-ie i musi go pokazać.
        boolean pending = PendingProduct.isPending(item.itm8(), item.ean());
        String field = pending ? CARD_EAN : CARD_ITM8;
        return List.of(
                MacroSteps.step("usunięcie artykułu " + card),
                "# " + number + ": " + item.name() + " (ITM8 " + card + ")",
                web("WEBWAIT", field, "", PAGE_TIMEOUT_MS),
                web("WEBKEY", field, "^a" + card + "{Enter}"),
                web("WEBIFVALUE", CARD_NAME, "\\S", loaded, LOAD_TIMEOUT_MS),
                "LABEL|" + loaded,
                "IFDIALOG|" + DIALOG + "|" + HISTORY_QUESTION + "|Non|" + noHistory + "|" + DIALOG_MS,
                jump(absent, ""),
                "LABEL|" + noHistory,
                // Karta bez kodu CN pokazuje o tym komunikat; do usunięcia kod nie jest potrzebny.
                "WEBDIALOG|" + ALERT + "|Kody CN|Fermer|" + ALERT_MS,
                "WEBIFSEEN|" + ALERT + "|Fermer|" + noAlert + "|" + ALERT_MS,
                "STOP|Mercalys pokazał komunikat przy otwarciu karty artykułu " + card + ". Artykuł nie jest usunięty.",
                "LABEL|" + noAlert,
                web("WEBIFVALUE", CARD_NAME, "\\S", absent, EMPTY_CARD_MS),
                // Karta innego artykułu: błąd, zanim cokolwiek zniknie.
                web("WEBVALUE", field, "^0*" + card + "$", LOAD_TIMEOUT_MS),
                web("WEBIFVALUE", CARD_EAN, "^0*" + key(item.ean()) + "$", otherCode, SAME_ARTICLE_MS),
                jump(same, ""),
                "LABEL|" + otherCode,
                web("WEBIFVALUE", CARD_NAME, namePattern(item.name()), otherArticle, SAME_ARTICLE_MS),
                jump(same, ""),
                "LABEL|" + otherArticle,
                "STOP|Karta " + card + " ma w Mercalys inny kod EAN i inną nazwę niż artykuł do usunięcia. Artykuł nie "
                        + "jest usunięty.",
                "LABEL|" + same,
                web("WEBCLICK", DELETE),
                "WEBALERT|" + DIALOG + "|" + DELETE_QUESTION + "|Oui|" + LOAD_TIMEOUT_MS,
                "SLEEP|" + AFTER_CONFIRM_MS,
                "WEBIFSEEN|" + DIALOG + "|Oui|" + noQuestion + "|" + ALERT_MS,
                unknownMessage(card),
                "LABEL|" + noQuestion,
                "WEBIFSEEN|" + ALERT + "|Fermer|" + confirmed + "|" + ALERT_MS,
                unknownMessage(card),
                "LABEL|" + confirmed,
                web("WEBVALUE", CARD_NAME, "^$", PAGE_TIMEOUT_MS),
                web("WEBVALUE", CARD_ITM8, "^$", LOAD_TIMEOUT_MS),
                jump(end, DELETED + card),
                "LABEL|" + absent,
                jump(end, ABSENT + card),
                "LABEL|" + end);
    }

    /**
     * Nazwa z kartoteki na karcie: liczą się litery i cyfry bez wielkości, reszta (odstępy, znaki, polskie litery)
     * dowolna. Bez nazwy nic nie pasuje.
     */
    static String namePattern(String name) {
        String letters = name == null ? "" : name.replaceAll("[^A-Za-z0-9]+", " ").strip();
        return letters.isEmpty() ? "^(?!)" : "(?i)^[^A-Za-z0-9]*" + letters.replace(" ", "[^A-Za-z0-9]+");
    }

    private static String unknownMessage(String card) {
        return "STOP|Mercalys pokazał nieznany komunikat przy usuwaniu artykułu " + card
                + ". Sprawdź na komputerze sklepu, czy artykuł jest usunięty.";
    }

    /** Wynik artykułu z kroku, który makro skończyło. */
    public static Outcome outcome(String itm8, String message) {
        Matcher matcher = ABSENT_LINE.matcher(message == null ? "" : message.replace("\r", ""));
        while (matcher.find()) {
            if (matcher.group(1).equals(key(itm8))) {
                return Outcome.ABSENT;
            }
        }
        return Outcome.DELETED;
    }

    /** Kod bez znaków spoza cyfr i bez zer wiodących. */
    public static String key(String code) {
        return code == null ? "" : code.replaceAll("\\D", "").replaceFirst("^0+", "");
    }

    /** Przeskok z opcjonalnym wpisem do podsumowania: okna o takim numerze nigdy nie ma. */
    private static String jump(String label, String note) {
        return "WEBIFSEEN|ahk_id 1|brak|" + label + "|0" + (note.isEmpty() ? "" : "|" + note);
    }

    private static String web(String command, Object... args) {
        StringBuilder line = new StringBuilder(command).append('|').append(WINDOW);
        for (Object arg : args) {
            line.append('|').append(arg);
        }
        return line.toString();
    }
}
