package com.intermanage.backend.promotion.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.intermanage.backend.agent.component.ArticleCard;
import com.intermanage.backend.agent.component.PendingLabelsMacro;
import com.intermanage.backend.importguide.component.ReportSaveMacro;
import com.intermanage.backend.produce.component.RegularPriceMacro;
import com.intermanage.backend.product.component.PendingProduct;

/**
 * Zmiana cen z asystenta. Każdy artykuł: cena zakupu na Karcie Artykułu (gdy jest w zleceniu), potem cena sprzedaży
 * w taryfie ({@link RegularPriceMacro#tariff}). Na końcu wydruk oczekujących etykiet i dopiero po nim ceny na kasy.
 *
 * <p>Pole ceny zakupu bywa zablokowane i wtedy zostaje bez zmian; mówi o tym linia „Pominięto” w podsumowaniu, a cena
 * sprzedaży idzie dalej. Tak samo, gdy na karcie jest rabat (cena netto wyszłaby inna) albo gdy po wpisaniu ceny zakupu
 * Mercalys przeliczył cenę sprzedaży. Zapis potwierdza karta wczytana od nowa, więc makro puszczone drugi raz niczego
 * nie psuje.
 */
public final class PriceChangeMacro {

    /** {@code WEBIFENABLED} (czy pole da się zmienić) ma RetiloDo od tej wersji; potrzebne tylko cenie zakupu. */
    public static final String PLAYER_VERSION = "1.52";
    public static final int PLAYER_MAJOR = 1;
    public static final int PLAYER_MINOR = 52;

    private static final String ALERT = "okno dialogowe strony";
    private static final int PAGE_TIMEOUT_MS = 30_000;
    private static final int LOAD_TIMEOUT_MS = 15_000;
    private static final int FIELD_MS = 5_000;
    private static final int OPTIONAL_DIALOG_MS = 3_000;
    private static final int SHORT_MS = 1_500;
    private static final String CARD_ITM8 = "txtZ1_CodeITM_TxtBox";
    private static final String CARD_EAN = "txtZ4_CodeEAN_TxtBox";
    private static final String PURCHASE_GROSS = "txmZ17_PABrut_TxtBox";
    private static final String DISCOUNT = "txnZ20_Remise_TxtBox";
    private static final String PURCHASE_NET = "txmZ21_PANet_TxtBox";
    private static final String SALE_PRICE = "txmZ25_PrixVente_TxtBox";
    private static final String APPROVE = "btnB6_Valider_LnkBouton";
    private static final String RESET = "btnB2_RAZ_LnkBouton";
    private static final String SAVE_QUESTIONS = "zachowa;Utworzy;strat;Minimalna cena";
    private static final String LEAVE_QUESTIONS = "zachowa;zapis";
    private static final String PRICE_VAR = "CENASPRZEDAZY";
    private static final Pattern SKIPPED = Pattern.compile("^Pominięto (\\d+): (.+)$", Pattern.MULTILINE);

    /** {@code price} pusta = bez zmiany ceny sprzedaży, {@code purchasePrice} (netto) pusta = bez zmiany ceny zakupu. */
    public record Item(String ean, String itm8, String name, BigDecimal price, BigDecimal purchasePrice,
            String vatCode) {
    }

    private PriceChangeMacro() {
    }

    public static String build(List<Item> items, LocalDate today) {
        List<String> out = new ArrayList<>(List.of("# Zmiany cen: " + items.size(), ReportSaveMacro.OPEN_LINE));
        out.addAll(ArticleCard.openEmpty());
        for (int index = 0; index < items.size(); index++) {
            Item item = items.get(index);
            out.add("# " + (index + 1) + "/" + items.size() + ": " + item.name() + " (ITM8 " + key(item.itm8()) + ")");
            if (item.purchasePrice() != null) {
                out.addAll(purchase(item));
            }
            if (item.price() != null) {
                RegularPriceMacro.tariff(out, new RegularPriceMacro.Item(item.ean(), item.itm8(), item.price(),
                        item.vatCode(), true), today);
            }
        }
        out.add(PendingLabelsMacro.LABELS_LINE);
        out.add(PendingLabelsMacro.TILLS_LINE);
        out.add("WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
    }

    /** Czy makro sprawdza blokadę pola ceny zakupu, więc potrzebuje RetiloDo od {@link #PLAYER_VERSION}. */
    public static boolean checksFields(String macro) {
        return macro.contains("WEBIFENABLED|");
    }

    /** Czego makro nie zmieniło: ITM8 bez zer wiodących → powód. */
    public static Map<String, String> skipped(String message) {
        Map<String, String> result = new LinkedHashMap<>();
        Matcher matcher = SKIPPED.matcher(message == null ? "" : message.replace("\r", ""));
        while (matcher.find()) {
            result.putIfAbsent(matcher.group(1), matcher.group(2).strip());
        }
        return result;
    }

    /** Od pustej Karty Artykułu do pustej: pole ceny zakupu brutto, a netto ma potem pokazać nową cenę. */
    private static List<String> purchase(Item item) {
        String card = key(item.itm8());
        String price = item.purchasePrice().setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
        String wanted = "^\\s*0*" + price + "0*\\s*$";
        String change = "zakup-zmiana-" + card;
        String locked = "zakup-blokada-" + card;
        String discount = "zakup-rabat-" + card;
        String refused = "zakup-nie-przyjety-" + card;
        String recalculated = "zakup-przeliczony-" + card;
        String notSaved = "zakup-nie-zapisany-" + card;
        String noCard = "zakup-brak-karty-" + card;
        String clear = "zakup-koniec-" + card;
        List<String> out = new ArrayList<>();
        out.add("# Cena zakupu " + price);
        out.addAll(openCard(item, noCard));
        out.add(web("WEBIFVALUE", PURCHASE_NET, wanted, change, SHORT_MS));
        out.add(jump(clear, "Bez zmian " + card + ": cena zakupu to już " + price));
        out.add("LABEL|" + change);
        out.add(web("WEBIFENABLED", PURCHASE_GROSS, locked, OPTIONAL_DIALOG_MS));
        out.add(web("WEBIFVALUE", DISCOUNT, "^\\s*[0,.]*\\s*$", discount, SHORT_MS));
        out.add(web("WEBREAD", SALE_PRICE, PRICE_VAR, "^[\\d,]*$", FIELD_MS));
        out.add(web("WEBKEY", PURCHASE_GROSS, "^a" + price + "{Tab}"));
        out.add(dialog(SAVE_QUESTIONS, "Oui", OPTIONAL_DIALOG_MS));
        out.add(web("WEBIFVALUE", PURCHASE_GROSS, wanted, refused, FIELD_MS));
        out.add(web("WEBIFVALUE", PURCHASE_NET, wanted, refused, FIELD_MS));
        out.add(web("WEBIFVALUE", SALE_PRICE, "^%" + PRICE_VAR + "%$", recalculated, SHORT_MS));
        out.add(web("WEBVALUE", identity(item), "^0*" + card + "$"));
        out.add(web("WEBCLICK", APPROVE));
        out.add(closeAlert());
        out.add(dialog(SAVE_QUESTIONS, "Oui", OPTIONAL_DIALOG_MS));
        out.add(dialog(SAVE_QUESTIONS, "Oui", SHORT_MS));
        out.add(closeAlert());
        out.add("SLEEP|" + SHORT_MS);

        // O zapisie świadczy dopiero karta wczytana od nowa.
        out.addAll(clearCard("zakup-pusta-1-" + card));
        out.addAll(openCard(item, noCard));
        out.add(web("WEBIFVALUE", PURCHASE_NET, wanted, notSaved, FIELD_MS));
        out.add(jump(clear, "Ustawiono " + card + ": cena zakupu " + price));

        out.addAll(skip(locked, clear, card, "ceny zakupu nie da się zmienić, pole na karcie jest zablokowane"));
        out.addAll(skip(discount, clear, card, "na karcie jest rabat, cenę zakupu trzeba zmienić ręcznie"));
        out.addAll(skip(refused, clear, card, "Mercalys nie przyjął ceny zakupu " + price));
        out.addAll(skip(recalculated, clear, card, "po wpisaniu ceny zakupu Mercalys przeliczył cenę sprzedaży, więc "
                + "cena zakupu została bez zmian"));
        out.addAll(skip(notSaved, clear, card, "Mercalys nie zapisał ceny zakupu, zmień ją ręcznie"));
        out.addAll(skip(noCard, clear, card, "nie otworzyła się karta artykułu, cena zakupu bez zmian"));
        out.add("LABEL|" + clear);
        out.add(closeAlert());
        out.addAll(clearCard("zakup-pusta-2-" + card));
        return out;
    }

    /** Karta jest przed tym pusta, więc nazwa znaczy, że wczytał się wpisany artykuł. */
    private static List<String> openCard(Item item, String noCard) {
        String card = key(item.itm8());
        return List.of(
                web("WEBWAIT", identity(item), "", PAGE_TIMEOUT_MS),
                web("WEBKEY", identity(item), "^a" + card + "{Enter}"),
                // Komunikat (kody CN, VAT) wstrzymuje wczytanie karty.
                closeAlert(),
                web("WEBIFVALUE", ArticleCard.NAME, "\\S", noCard, LOAD_TIMEOUT_MS),
                closeAlert(),
                web("WEBIFVALUE", identity(item), "^0*" + card + "$", noCard, FIELD_MS));
    }

    private static List<String> clearCard(String empty) {
        return List.of(
                web("WEBIFVALUE", ArticleCard.NAME, "\\S", empty, SHORT_MS),
                web("WEBCLICK", RESET),
                dialog(LEAVE_QUESTIONS, "Non", SHORT_MS),
                "LABEL|" + empty,
                web("WEBVALUE", ArticleCard.NAME, "^\\s*$", PAGE_TIMEOUT_MS));
    }

    /** Artykuł sprzed raportu kartoteki nie ma u nas ITM8: karta otwiera się po EAN-ie. */
    private static String identity(Item item) {
        return PendingProduct.isPending(item.itm8(), item.ean()) ? CARD_EAN : CARD_ITM8;
    }

    private static List<String> skip(String label, String end, String card, String reason) {
        return List.of("LABEL|" + label, jump(end, "Pominięto " + card + ": " + reason));
    }

    /** Bezwarunkowy przeskok z wpisem do podsumowania: okna o takim numerze nigdy nie ma. */
    private static String jump(String label, String note) {
        return "WEBIFSEEN|ahk_id 1|brak|" + label + "|0|" + note;
    }

    private static String closeAlert() {
        return "WEBDIALOG|" + ALERT + "|*|Fermer|" + SHORT_MS;
    }

    private static String dialog(String questions, String button, int timeoutMs) {
        return "WEBDIALOG|Les Mousquetaires|" + questions + "|" + button + "|" + timeoutMs;
    }

    private static String web(String command, Object... args) {
        StringBuilder line = new StringBuilder(command).append("|Mercalys");
        for (Object arg : args) {
            line.append('|').append(arg);
        }
        return line.toString();
    }

    private static String key(String code) {
        return code.replaceFirst("^0+", "");
    }
}
