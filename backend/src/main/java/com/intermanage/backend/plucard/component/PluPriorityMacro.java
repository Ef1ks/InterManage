package com.intermanage.backend.plucard.component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Kod PLU na EAN-ie priorytetowym artykułu wagowego (rejony 32 i 33), składany przez serwer: ta sama treść idzie do
 * schowka i na komputer sklepu. Raport kartoteki podaje PLU EAN-u priorytetowego, więc artykuł z PLU na innym kodzie
 * ma w raporcie dziurę.
 *
 * <p>Każdy artykuł: Karta Artykułu po EAN-ie priorytetowym (jednostka miary inna niż kg: kg i Zatwierdź), „Kod EAN13”
 * (ar-e005), dwuklik w wiersz EAN-u priorytetowego. Gdy ma już kod PLU, nic nie zmienia. Inaczej sprawdza po kolei
 * pozostałe kody wagi artykułu (multikody, których w Mercalys już nie ma, pomija): pierwszy z kodem PLU ma odczytaną
 * Kartę PLU (Zestaw, Producent, Przechowywanie, termin spożycia), a potem „Usuń PLU” i „Usunięcie kodu PLU waga N. Czy
 * potwierdzasz?” = Tak (skan 9.12.2026: pola PLU czyszczą się od razu, bez Zatwierdź). Na EAN-ie priorytetowym nowy kod
 * PLU jak w {@link PluCardMacro}: jednostka kg, sekcja wagi, numer klawisza wagi jako kod PLU, typ na wagę, Zatwierdź,
 * Tak; Karta PLU z odczytanymi tekstami (gdy stare PLU było), „KOD: &lt;PLU&gt;” w tekście dowolnym i format etykiety.
 * Mercalys sam dodaje artykuł do oczekujących etykiet, więc cenówkę z nowym kodem drukuje makro oczekujących etykiet.
 *
 * <p>Pominięte artykuły mają w wyniku linię „Pominięto &lt;ITM8&gt;: powód” ({@link #skipped}).
 */
public final class PluPriorityMacro {

    private static final String WINDOW = "Mercalys";
    private static final String DIALOG = "Les Mousquetaires";
    private static final String GRID = "dgDetail";
    private static final int PAGE_TIMEOUT_MS = 30_000;
    private static final int LOAD_TIMEOUT_MS = 15_000;
    private static final int ROW_TIMEOUT_MS = 3_000;
    private static final int AFTER_CONFIRM_MS = 1_500;
    private static final int CARD_DIALOG_TIMEOUT_MS = 3_000;
    private static final int SCALE_KEY_TIMEOUT_MS = 15_000;
    private static final int EMPTY_CARD_MS = 2_000;
    private static final String KG_UNIT = "2";
    private static final String WEIGHED_PLU_TYPE = "2";
    /** Ostatni argument WEBREAD: odczytana wartość wraca z wynikiem makra (nowy kod PLU). */
    private static final int REPORT = 1;

    // Odczytane wartości (WEBREAD), wstawiane w kolejne linie jako %NAZWA%.
    private static final String PLU = "PLU";
    private static final String OLD_PLU = "STAREPLU";
    private static final String COMPOSITION_VAR = "SKLAD";
    private static final String PRODUCER_VAR = "PRODUCENT";
    private static final String STORAGE_VAR = "PRZECHOWYWANIE";
    private static final String SHELF_LIFE_VAR = "TERMIN";

    private static final String ARTICLE_TAB = "mnTp_ARTICLE";
    private static final String ARTICLE_MENU = "mnTv_ARTICLE_ar-e001_FicheArticle";
    private static final String EAN_FIELD = "txtZ4_CodeEAN_TxtBox";
    private static final String ITM8_FIELD = "txtZ1_CodeITM_TxtBox";
    private static final String CARD_NAME = "txtZ6_Libelle_TxtBox";
    private static final String CARD_UNIT = "lstZ28_Unite_TxtBox";
    private static final String EAN_CODES = "lnkZ4_CodeEAN_LnkAviso";
    private static final String EAN_DETAIL = "txtZ02_CodeEAN_TxtBox";
    private static final String EAN_UNIT = "lstZ05_Unite_TxtBox";
    private static final String PLU_TYPE = "lstZ16_TypePLU_TxtBox";
    private static final String SECTION = "lstZ11_SectionPLUCode_TxtBox";
    private static final String SCALE_KEY = "txeZ14_ToucheBalance_TxtBox";
    private static final String PLU_FIELD = "txtZ12_CodePLU_TxtBox";
    private static final String EAN_APPROVE = "btnB4_Valider_LnkBouton";
    private static final String DELETE_PLU = "btnB7_SupprimerPLU_LnkBouton";
    private static final String DELETE_QUESTION = "Usuni";
    private static final String PLU_CARD = "btnB6_FichePLU_LnkBouton";
    private static final String PLU_CARD_EAN = "txtZ03_CodeEAN_TxtBox";
    private static final String COMPOSITION = "txtZ15_Composition_TxtBox";
    private static final String PRODUCER = "txtZ16_Fabricant_TxtBox";
    private static final String STORAGE = "txtZ17_MsgConservation_TxtBox";
    private static final String SHELF_LIFE = "txtZ10_DateLimiteConso_TxtBox";
    private static final String PLU_CARD_APPROVE = "btnB5_Valider_LnkBouton";
    private static final String FREE_TEXT = "lnkZ42_TexteLibre_LnkAviso";
    private static final String COMMENT = "txtZ1_Commentaire1_TxtBox";
    private static final String FREE_TEXT_APPROVE = "btnB2_Valider_LnkBouton";
    private static final String LABEL_FORMAT = "lstZ37_FormatEtiq_TxtBox";
    private static final String CARD_APPROVE = "btnB6_Valider_LnkBouton";
    private static final String BACK = "btnB1_Retour_LnkBouton";
    private static final String RESET = "btnB2_RAZ_LnkBouton";
    private static final String KEEP_TEXT = "zachowa";
    /** Pytania po Zatwierdź na karcie: zapis, utworzenie i, czasem, sprzedaż ze stratami. */
    private static final String CARD_CONFIRM_TEXT = "zachowa;Utworzy;stratami";
    private static final String ANY_TEXT = "^[\\s\\S]*$";

    private static final String SKIPPED = "Pominięto ";
    private static final String END = "koniec-";
    private static final Pattern SKIPPED_LINE = Pattern.compile("^" + SKIPPED + "(\\d+): (.+)$", Pattern.MULTILINE);
    private static final Pattern STOPPED_AT = Pattern.compile("na linii (\\d+)");

    /**
     * {@code ean}: EAN priorytetowy (kod wagi), {@code otherEans}: pozostałe kody wagi artykułu, na których może być
     * stare PLU.
     */
    public record Item(String itm8, String ean, String name, List<String> otherEans) {
    }

    /** Sekcja wagi i format etykiety nowego kodu PLU (jak w Karcie PLU: {@code app.plu-card.*}). */
    public record Settings(String section, String labelFormat) {
    }

    private PluPriorityMacro() {
    }

    public static String build(List<Item> items, Settings settings) {
        List<String> out = new ArrayList<>();
        out.add("# PLU na kodzie priorytetowym: " + items.size());
        out.add(ReportSaveMacro.OPEN_LINE);
        out.add(web("WEBENSURE", ARTICLE_MENU, ARTICLE_TAB));
        out.add(web("WEBCLICK", ARTICLE_MENU));
        out.add("SLEEP|" + AFTER_CONFIRM_MS);
        out.add(web("WEBWAIT", EAN_FIELD, "", PAGE_TIMEOUT_MS));
        for (int index = 0; index < items.size(); index++) {
            out.addAll(steps(items.get(index), index + 1, items.size(), settings));
        }
        out.add(MacroSteps.END);
        out.add("WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
    }

    private static List<String> steps(Item item, int number, int count, Settings settings) {
        String card = key(item.itm8());
        String ean = item.ean().replaceFirst("^0+", "");
        String unitOk = "jednostka-" + card;
        String moved = "przenies-" + card;
        String hasPlu = "ma-plu-" + card;
        String noRow = "brak-wiersza-" + card;
        String noCard = "brak-karty-" + card;
        String otherEan = "inny-ean-" + card;
        String clear = "czysc-" + card;
        List<String> out = new ArrayList<>();
        out.add(MacroSteps.step("artykuł " + card + ", PLU na " + ean));
        out.add("# " + number + "/" + count + ": " + item.name() + " (ITM8 " + card + "), PLU na " + ean);
        out.add(web("WEBWAIT", EAN_FIELD, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBKEY", EAN_FIELD, "^a" + ean + "{Enter}"));
        out.add(web("WEBIFVALUE", ITM8_FIELD, "^0*[1-9]\\d*$", noCard, LOAD_TIMEOUT_MS));
        out.add(web("WEBIFVALUE", EAN_FIELD, eanValue(ean), otherEan, ROW_TIMEOUT_MS));
        // Jednostka miary karty inna niż kg: kg i zapis karty, zanim makro wejdzie w EAN-y.
        out.add(web("WEBIFVALUE", CARD_UNIT, "^(?!\\s*0*" + KG_UNIT + "\\s*$)", unitOk, 500));
        out.add(web("WEBKEY", CARD_UNIT, "^a" + KG_UNIT + "{Tab}"));
        out.add(web("WEBVALUE", CARD_UNIT, "^0*" + KG_UNIT + "$"));
        out.add(web("WEBCLICK", CARD_APPROVE));
        out.add(dialog("WEBDIALOG", CARD_CONFIRM_TEXT, "Oui", CARD_DIALOG_TIMEOUT_MS));
        out.add(dialog("WEBDIALOG", CARD_CONFIRM_TEXT, "Oui", AFTER_CONFIRM_MS));
        out.add("SLEEP|" + AFTER_CONFIRM_MS);
        out.add(web("WEBVALUE", ITM8_FIELD, "^0*[1-9]\\d*$", PAGE_TIMEOUT_MS));
        out.add(web("WEBVALUE", CARD_UNIT, "^0*" + KG_UNIT + "$", PAGE_TIMEOUT_MS));
        out.add("LABEL|" + unitOk);
        out.add(web("WEBWAIT", EAN_CODES, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBCLICK", EAN_CODES));
        out.add(web("WEBWAIT", EAN_DETAIL, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBIFDBLROW", GRID, ean, noRow, LOAD_TIMEOUT_MS));
        out.add(web("WEBVALUE", EAN_DETAIL, eanValue(ean), PAGE_TIMEOUT_MS));
        // Kod PLU już jest na EAN-ie priorytetowym (np. ktoś założył go po raporcie): nic do zrobienia.
        out.add(web("WEBIFVALUE", PLU_FIELD, "^0?$", hasPlu, 1000));

        // Stare PLU na innym kodzie wagi: Karta PLU odczytana, potem PLU usunięte. Pierwszy taki kod wystarczy.
        List<String> others = item.otherEans().stream().map(code -> code.replaceFirst("^0+", ""))
                .filter(code -> !code.equals(ean)).distinct().toList();
        for (int index = 0; index < others.size(); index++) {
            String old = others.get(index);
            String next = "nie-" + (index + 1) + "-" + card;
            out.add("# Stary kod " + old);
            out.add(web("WEBIFDBLROW", GRID, old, next, ROW_TIMEOUT_MS));
            out.add(web("WEBVALUE", EAN_DETAIL, eanValue(old), PAGE_TIMEOUT_MS));
            out.add(web("WEBIFVALUE", PLU_FIELD, "^0*[1-9]\\d{0,3}$", next, 1000));
            out.add(web("WEBREAD", PLU_FIELD, OLD_PLU, "^\\d{1,4}$", PAGE_TIMEOUT_MS));
            out.add(web("WEBCLICK", PLU_CARD));
            out.add(web("WEBWAIT", COMPOSITION, "", PAGE_TIMEOUT_MS));
            out.add(web("WEBVALUE", PLU_CARD_EAN, eanValue(old), PAGE_TIMEOUT_MS));
            out.add(web("WEBREAD", COMPOSITION, COMPOSITION_VAR, ANY_TEXT, PAGE_TIMEOUT_MS));
            out.add(web("WEBREAD", PRODUCER, PRODUCER_VAR, ANY_TEXT, PAGE_TIMEOUT_MS));
            out.add(web("WEBREAD", STORAGE, STORAGE_VAR, ANY_TEXT, PAGE_TIMEOUT_MS));
            out.add(web("WEBREAD", SHELF_LIFE, SHELF_LIFE_VAR, "^\\s*\\d*\\s*$", PAGE_TIMEOUT_MS));
            out.add(web("WEBCLICK", BACK));
            out.add(dialog("WEBDIALOG", KEEP_TEXT, "Non", AFTER_CONFIRM_MS));
            out.add(web("WEBWAIT", EAN_DETAIL, "", PAGE_TIMEOUT_MS));
            out.add(web("WEBDBLROW", GRID, old, PAGE_TIMEOUT_MS));
            out.add(web("WEBVALUE", EAN_DETAIL, eanValue(old), PAGE_TIMEOUT_MS));
            out.add(web("WEBVALUE", PLU_FIELD, "^0*%" + OLD_PLU + "%$"));
            out.add(web("WEBCLICK", DELETE_PLU));
            out.add(dialog("WEBWAIT", "Oui", DELETE_QUESTION, PAGE_TIMEOUT_MS));
            out.add(dialog("WEBCLICK", "Oui"));
            out.add("SLEEP|" + AFTER_CONFIRM_MS);
            out.add(web("WEBVALUE", PLU_FIELD, "^0?$", PAGE_TIMEOUT_MS));
            out.add(jump(moved, "Artykuł " + card + ": PLU %" + OLD_PLU + "% usunięte z kodu " + old));
            out.add("LABEL|" + next);
        }

        // Żaden kod nie miał PLU: nowe, bez tekstów Karty PLU.
        out.addAll(create(ean, settings, false));
        out.add(jump(clear, ""));
        out.add("LABEL|" + moved);
        out.addAll(create(ean, settings, true));
        out.add(jump(clear, ""));

        out.add("LABEL|" + hasPlu);
        out.add(web("WEBCLICK", BACK));
        out.add(web("WEBWAIT", RESET, "", PAGE_TIMEOUT_MS));
        out.add(jump(clear, "Artykuł " + card + ": kod PLU już jest na kodzie priorytetowym " + ean));
        out.add("LABEL|" + noRow);
        out.add(web("WEBCLICK", BACK));
        out.add(web("WEBWAIT", RESET, "", PAGE_TIMEOUT_MS));
        out.add(jump(clear, skippedLine(card, "na liście kodów EAN nie ma kodu priorytetowego " + ean)));
        out.add("LABEL|" + noCard);
        out.add(dialog("WEBDIALOG", "istniej;nieznany;nie znaleziono", "Fermer", AFTER_CONFIRM_MS));
        out.add(jump(clear, skippedLine(card, "karta z EAN-em " + ean + " się nie otworzyła")));
        out.add("LABEL|" + otherEan);
        out.add(jump(clear, skippedLine(card, "karta pokazuje inny EAN niż " + ean)));

        // ZER. po skończonym artykule (na pustej karcie jest wyłączony).
        out.add("LABEL|" + clear);
        String empty = "pusta-" + card;
        out.add(web("WEBIFVALUE", CARD_NAME, "\\S", empty, EMPTY_CARD_MS));
        out.add(web("WEBCLICK", RESET));
        out.add(web("WEBVALUE", EAN_FIELD, "^$", PAGE_TIMEOUT_MS));
        out.add("LABEL|" + empty);
        out.add("LABEL|" + END + card);
        return out;
    }

    /**
     * Nowy kod PLU na EAN-ie priorytetowym (ar-e005): sekcja (nadaje numer klawisza wagi), kod PLU, dopiero potem typ
     * PLU, Zatwierdź; z {@code copyCard} Karta PLU z tekstami odczytanymi ze starego kodu. Potem tekst dowolny i format
     * etykiety na karcie artykułu.
     */
    private static List<String> create(String ean, Settings settings, boolean copyCard) {
        List<String> out = new ArrayList<>();
        out.add("# Nowy kod PLU na " + ean + ", sekcja wagi " + settings.section());
        out.add(web("WEBDBLROW", GRID, ean, PAGE_TIMEOUT_MS));
        out.add(web("WEBVALUE", EAN_DETAIL, eanValue(ean), PAGE_TIMEOUT_MS));
        out.add(web("WEBKEY", EAN_UNIT, "^a" + KG_UNIT + "{Tab}"));
        out.add(web("WEBVALUE", EAN_UNIT, "^0*" + KG_UNIT + "$"));
        out.add(web("WEBKEY", SECTION, "^a" + settings.section() + "{Tab}"));
        out.add(web("WEBREAD", SCALE_KEY, PLU, "^[1-9]\\d{0,3}$", SCALE_KEY_TIMEOUT_MS, REPORT));
        out.add(web("WEBKEY", PLU_FIELD, "^a%" + PLU + "%{Tab}"));
        out.add(web("WEBVALUE", PLU_FIELD, "^%" + PLU + "%$"));
        out.add(web("WEBKEY", PLU_TYPE, "^a" + WEIGHED_PLU_TYPE + "{Tab}"));
        out.add(web("WEBVALUE", PLU_TYPE, "^" + WEIGHED_PLU_TYPE + "$"));
        out.add(web("WEBVALUE", EAN_UNIT, "^0*" + KG_UNIT + "$"));
        out.add(web("WEBCLICK", EAN_APPROVE));
        out.add(dialog("WEBWAIT", "Oui", KEEP_TEXT, PAGE_TIMEOUT_MS));
        out.add(dialog("WEBCLICK", "Oui"));
        out.add("SLEEP|" + AFTER_CONFIRM_MS);
        if (copyCard) {
            // Po zapisie szczegóły wiersza są puste: wiersz jeszcze raz i Karta PLU ze starymi tekstami.
            out.add(web("WEBWAIT", EAN_DETAIL, "", PAGE_TIMEOUT_MS));
            out.add(web("WEBDBLROW", GRID, ean, PAGE_TIMEOUT_MS));
            out.add(web("WEBVALUE", EAN_DETAIL, eanValue(ean), PAGE_TIMEOUT_MS));
            out.add(web("WEBCLICK", PLU_CARD));
            out.add(web("WEBWAIT", COMPOSITION, "", PAGE_TIMEOUT_MS));
            out.add(web("WEBVALUE", PLU_CARD_EAN, eanValue(ean), PAGE_TIMEOUT_MS));
            out.add(web("WEBSET", COMPOSITION, "%" + COMPOSITION_VAR + "%", PAGE_TIMEOUT_MS));
            out.add(web("WEBSET", PRODUCER, "%" + PRODUCER_VAR + "%", PAGE_TIMEOUT_MS));
            out.add(web("WEBSET", STORAGE, "%" + STORAGE_VAR + "%", PAGE_TIMEOUT_MS));
            out.add(web("WEBSET", SHELF_LIFE, "%" + SHELF_LIFE_VAR + "%", PAGE_TIMEOUT_MS));
            out.add(web("WEBCLICK", PLU_CARD_APPROVE));
            out.add(dialog("WEBWAIT", "Oui", KEEP_TEXT, PAGE_TIMEOUT_MS));
            out.add(dialog("WEBCLICK", "Oui"));
            out.add("SLEEP|" + AFTER_CONFIRM_MS);
            out.add(web("WEBCLICK", BACK));
            out.add(web("WEBWAIT", EAN_DETAIL, "", PAGE_TIMEOUT_MS));
        }
        out.add(web("WEBCLICK", BACK));
        out.add(web("WEBWAIT", FREE_TEXT, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBCLICK", FREE_TEXT));
        out.add(web("WEBWAIT", COMMENT, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBSET", COMMENT, "KOD: %" + PLU + "%", PAGE_TIMEOUT_MS));
        out.add(web("WEBVALUE", COMMENT, "^KOD: %" + PLU + "%$"));
        out.add(web("WEBCLICK", FREE_TEXT_APPROVE));
        out.add(dialog("WEBWAIT", "Oui", KEEP_TEXT, PAGE_TIMEOUT_MS));
        out.add(dialog("WEBCLICK", "Oui"));
        out.add("SLEEP|" + AFTER_CONFIRM_MS);
        out.add(web("WEBCLICK", BACK));
        out.add(web("WEBWAIT", LABEL_FORMAT, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBVALUE", EAN_FIELD, eanValue(ean), PAGE_TIMEOUT_MS));
        out.add(web("WEBKEY", LABEL_FORMAT, "^a" + settings.labelFormat() + "{Tab}"));
        out.add(web("WEBVALUE", LABEL_FORMAT, "^" + settings.labelFormat() + "$"));
        out.add(web("WEBCLICK", CARD_APPROVE));
        out.add(dialog("WEBDIALOG", CARD_CONFIRM_TEXT, "Oui", CARD_DIALOG_TIMEOUT_MS));
        out.add(dialog("WEBDIALOG", CARD_CONFIRM_TEXT, "Oui", AFTER_CONFIRM_MS));
        out.add("SLEEP|" + AFTER_CONFIRM_MS);
        return out;
    }

    private static String eanValue(String ean) {
        return "^0*" + ean + "$";
    }

    /**
     * Bezwarunkowy przeskok z opcjonalnym wpisem do podsumowania: okna o takim numerze nigdy nie ma, więc WEBIFSEEN
     * przeskakuje od razu.
     */
    private static String jump(String label, String note) {
        return "WEBIFSEEN|ahk_id 1|brak|" + label + "|0" + (note.isEmpty() ? "" : "|" + note);
    }

    private static String skippedLine(String card, String reason) {
        return SKIPPED + card + ": " + reason;
    }

    /** Pominięte artykuły z wyniku makra: ITM8 (bez zer wiodących) i powód. */
    public static Map<String, String> skipped(String message) {
        Map<String, String> result = new LinkedHashMap<>();
        Matcher matcher = SKIPPED_LINE.matcher(message == null ? "" : message.replace("\r", ""));
        while (matcher.find()) {
            result.put(matcher.group(1), matcher.group(2).strip());
        }
        return result;
    }

    /**
     * Artykuły skończone przed błędem, po numerze linii z opisu błędu. Odtwarzacz liczy też pierwszą linię z
     * identyfikatorem wyniku, którą dokłada agent.
     */
    public static Set<String> completed(String macro, String message) {
        Matcher matcher = STOPPED_AT.matcher(message == null ? "" : message);
        Set<String> result = new LinkedHashSet<>();
        if (matcher.find()) {
            String[] lines = macro.split("\r\n");
            int stoppedAt = Integer.parseInt(matcher.group(1)) - 2; // indeks od 0, bez linii agenta
            for (int index = 0; index < Math.min(lines.length, stoppedAt); index++) {
                if (lines[index].startsWith("LABEL|" + END)) {
                    result.add(lines[index].substring(("LABEL|" + END).length()));
                }
            }
        }
        return result;
    }

    /** Kod bez znaków spoza cyfr i bez zer wiodących. */
    public static String key(String code) {
        return code == null ? "" : code.replaceAll("\\D", "").replaceFirst("^0+", "");
    }

    /** Linia polecenia na oknie Mercalys. */
    private static String web(String command, Object... args) {
        StringBuilder line = new StringBuilder(command).append('|').append(WINDOW);
        for (Object arg : args) {
            line.append('|').append(arg);
        }
        return line.toString();
    }

    /** Linia polecenia na oknie pytania Mercalys („Les Mousquetaires”). */
    private static String dialog(String command, Object... args) {
        StringBuilder line = new StringBuilder(command).append('|').append(DIALOG);
        for (Object arg : args) {
            line.append('|').append(arg);
        }
        return line.toString();
    }
}
