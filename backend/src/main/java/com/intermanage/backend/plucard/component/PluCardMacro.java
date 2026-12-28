package com.intermanage.backend.plucard.component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.intermanage.backend.agent.component.PendingLabelsMacro;
import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.importguide.component.ReportSaveMacro;
import com.intermanage.backend.plucard.entity.PluCardField;
import com.intermanage.backend.product.component.PendingProduct;

/**
 * Karta PLU jednego artykułu wagowego w Mercalys, składana przez serwer. Karta artykułu po EAN-ie (jednostka miary inna
 * niż kg: kg i Zatwierdź), „Kod EAN13” (ar-e005), dwuklik w wiersz z tym EAN-em. Artykuł bez kodu PLU dostaje go jak
 * w makrze „Kody PLU dla wagi” ({@code buildPluMacro} we froncie): jednostka kg, sekcja wagi, numer klawisza wagi
 * jako kod PLU, typ PLU na wagę (po kodzie), Zatwierdź, Tak; po Karcie PLU jeszcze „KOD: &lt;PLU&gt;” w tekście
 * dowolnym i format etykiety sekcji. Artykuł z kodem PLU ma zapisane tylko jednostkę i typ. W obu przypadkach potem jeszcze raz wiersz,
 * „Karta PLU” (ar-e125): Zestaw, Producent, Przechowywanie ({@code WEBSET}, bo teksty są długie) i termin spożycia
 * (tylko sery i wędliny), Zatwierdź, Tak, Powrót, Powrót i ZER. Pole bez tekstu zostaje bez zmian. Polecenia
 * odtwarzacza są dostępne od dawna (WEBDBLROW, WEBREAD, WEBIFVALUE, WEBSET, WEBGOTO), test Karty PLU przeszedł
 * 4.12.2026.
 *
 * <p>{@link #buildAll}: kilka artykułów z jednego „Tak” w asystencie. Każdy to krok makra z linią podsumowania
 * „Kod PLU &lt;kod 24&gt;: &lt;PLU&gt;” ({@link #outcomes}), a etykiety i ceny na kasy idą raz, po ostatnim artykule.
 */
public final class PluCardMacro {

    private static final String WINDOW = "Mercalys";
    private static final String DIALOG = "Les Mousquetaires";
    private static final String GRID = "dgDetail";
    private static final int PAGE_TIMEOUT_MS = 30000;
    private static final int AFTER_CONFIRM_MS = 1500;
    private static final int CARD_DIALOG_TIMEOUT_MS = 3000;
    private static final int SCALE_KEY_TIMEOUT_MS = 15000;
    private static final String KG_UNIT = "2";
    /** Typ PLU na wagę (2); na sztuki (1) wybiera się tylko w makrze z przeglądarki. */
    private static final String WEIGHED_PLU_TYPE = "2";
    private static final String PLU = "%PLU%";
    /** Ostatni argument WEBREAD: odczytana wartość wraca z wynikiem makra (kod PLU; ostatni odczyt = kod artykułu). */
    private static final int REPORT = 1;

    private static final String ARTICLE_TAB = "mnTp_ARTICLE";
    private static final String ARTICLE_MENU = "mnTv_ARTICLE_ar-e001_FicheArticle";
    private static final String EAN_FIELD = "txtZ4_CodeEAN_TxtBox";
    private static final String ITM8_FIELD = "txtZ1_CodeITM_TxtBox";
    private static final String CARD_UNIT = "lstZ28_Unite_TxtBox";
    private static final String EAN_CODES = "lnkZ4_CodeEAN_LnkAviso";
    private static final String EAN_DETAIL = "txtZ02_CodeEAN_TxtBox";
    private static final String EAN_UNIT = "lstZ05_Unite_TxtBox";
    private static final String PLU_TYPE = "lstZ16_TypePLU_TxtBox";
    private static final String SECTION = "lstZ11_SectionPLUCode_TxtBox";
    private static final String SCALE_KEY = "txeZ14_ToucheBalance_TxtBox";
    private static final String PLU_FIELD = "txtZ12_CodePLU_TxtBox";
    private static final String EAN_APPROVE = "btnB4_Valider_LnkBouton";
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
    private static final String DELETE_PLU = "btnB7_SupprimerPLU_LnkBouton";
    private static final String DELETE_QUESTION = "Usuni";
    private static final String OLD_PLU = "STAREPLU";
    // Teksty starej Karty PLU (WEBREAD), wpisywane w nową jako %NAZWA%.
    private static final String OLD_COMPOSITION = "SKLAD";
    private static final String OLD_PRODUCER = "PRODUCENT";
    private static final String OLD_STORAGE = "PRZECHOWYWANIE";
    private static final String OLD_SHELF_LIFE = "TERMIN";
    private static final String ANY_TEXT = "^[\\s\\S]*$";
    private static final String KEEP_TEXT = "zachowa";
    private static final String CARD_CONFIRM_TEXT = "zachowa;Utworzy";
    private static final String OUTCOME = "Kod PLU ";
    private static final Pattern OUTCOME_LINE = Pattern.compile("^" + OUTCOME + "(\\d+): *(\\d*)[ \\t]*$",
            Pattern.MULTILINE);

    /**
     * Co wpisać: teksty już oczyszczone ({@link PluText}); {@code null} = pole bez zmian. {@code ean}: kod wagi, na
     * którego wierszu powstaje PLU. {@code cardEan} i {@code itm8}: gdy kod wagi jest dodatkowym kodem artykułu (kod
     * PLU na prośbę z asystenta), karta otwiera się i sprawdza po ITM8, bo karta otwarta po
     * dodatkowym kodzie pokazuje kod priorytetowy; puste = karta po {@code ean}. Pusty {@code labelFormat} = format
     * etykiety zostaje. {@code replace}: kod PLU, który już jest, makro usuwa i zakłada od nowa, a teksty Karty PLU
     * przenosi (chyba że są nowe). {@code textsOnly}: kod PLU już jest i zmieniają się tylko teksty i termin Karty
     * PLU; jednostka karty i wiersza, typ PLU i numer zostają, a wiersz bez kodu PLU zatrzymuje makro. {@code clear}:
     * pola Karty PLU do wyczyszczenia. {@code remove}: makro tylko usuwa kod PLU.
     */
    public record Card(String ean, String name, String composition, String producer, String storage,
            Integer shelfLifeDays, String section, String labelFormat, String cardEan, String itm8,
            boolean replace, boolean textsOnly, Set<PluCardField> clear, boolean remove) {

        public Card(String ean, String name, String composition, String producer, String storage,
                Integer shelfLifeDays, String section, String labelFormat, String cardEan, String itm8,
                boolean replace, boolean textsOnly) {
            this(ean, name, composition, producer, storage, shelfLifeDays, section, labelFormat, cardEan, itm8,
                    replace, textsOnly, Set.of(), false);
        }

        public Card(String ean, String name, String composition, String producer, String storage,
                Integer shelfLifeDays, String section, String labelFormat, String cardEan, String itm8,
                boolean replace) {
            this(ean, name, composition, producer, storage, shelfLifeDays, section, labelFormat, cardEan, itm8,
                    replace, false);
        }

        public Card(String ean, String name, String composition, String producer, String storage,
                Integer shelfLifeDays, String section, String labelFormat) {
            this(ean, name, composition, producer, storage, shelfLifeDays, section, labelFormat, null, null);
        }

        public Card(String ean, String name, String composition, String producer, String storage,
                Integer shelfLifeDays, String section, String labelFormat, String cardEan, String itm8) {
            this(ean, name, composition, producer, storage, shelfLifeDays, section, labelFormat, cardEan, itm8, false);
        }
    }

    private PluCardMacro() {
    }

    public static String build(Card card) {
        List<String> out = new ArrayList<>();
        out.add("# Karta PLU: " + card.name() + " (" + card.ean() + ")");
        out.addAll(open());
        out.addAll(steps(card, ""));
        out.add("WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
    }

    /** Artykuły po kolei, każdy od pustej karty; oczekujące etykiety i ceny na kasy dopiero po ostatnim. */
    public static String buildAll(List<Card> cards) {
        List<String> out = new ArrayList<>();
        out.add("# Kody PLU: " + cards.size());
        out.addAll(open());
        for (int index = 0; index < cards.size(); index++) {
            Card card = cards.get(index);
            String done = "wpis-" + (index + 1);
            out.add(MacroSteps.step(step(card.ean())));
            out.add("# " + (index + 1) + "/" + cards.size() + ": " + card.name() + " (" + card.ean() + ")");
            out.add(web("WEBWAIT", EAN_FIELD, "", PAGE_TIMEOUT_MS));
            out.addAll(steps(card, "-" + (index + 1)));
            // Pusta karta: ITM8 tego artykułu nie uda wczytanego następnego.
            out.add(web("WEBVALUE", ITM8_FIELD, "^0*$", PAGE_TIMEOUT_MS));
            // Okna o takim numerze nigdy nie ma: sam wpis do podsumowania i przejście do linii niżej.
            out.add("WEBIFSEEN|ahk_id 1|brak|" + done + "|0|" + OUTCOME + card.ean() + ": "
                    + (card.remove() ? "" : PLU));
            out.add("LABEL|" + done);
        }
        out.add(MacroSteps.END);
        out.add(PendingLabelsMacro.LABELS_LINE);
        out.add(PendingLabelsMacro.TILLS_LINE);
        out.add("WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
    }

    /** Nazwa kroku artykułu w {@link #buildAll}. */
    public static String step(String ean) {
        return "kod PLU " + ean;
    }

    /** Gotowe artykuły z podsumowania makra: kod 24 → numer PLU bez zer wiodących (pusty = nieodczytany). */
    public static Map<String, String> outcomes(String message) {
        Map<String, String> result = new LinkedHashMap<>();
        Matcher matcher = OUTCOME_LINE.matcher(message == null ? "" : message.replace("\r", ""));
        while (matcher.find()) {
            result.put(matcher.group(1), matcher.group(2).replaceFirst("^0+", ""));
        }
        return result;
    }

    private static List<String> open() {
        return List.of(
                ReportSaveMacro.OPEN_LINE,
                web("WEBENSURE", ARTICLE_MENU, ARTICLE_TAB),
                web("WEBCLICK", ARTICLE_MENU),
                web("WEBWAIT", EAN_FIELD, "", PAGE_TIMEOUT_MS));
    }

    /** Cały artykuł na otwartym ekranie karty, do pustej karty po ZER. ({@code suffix}: końcówka etykiet). */
    private static List<String> steps(Card card, String suffix) {
        String ean = card.ean();
        String unitKg = "jednostka-kg" + suffix;
        String hasPlu = "ma-plu" + suffix;
        String end = "koniec" + suffix;
        String eanValue = "^0*" + ean.replaceFirst("^0+", "") + "$";
        // Artykuł z ITM8 otwiera się po nim: EAN z kartoteki mógł tymczasem przejść na inny artykuł. Wpisany ITM8 stoi w
        // polu od razu, więc na wczytanie karty czekamy przy EAN-ie.
        boolean byItm8 = card.itm8() != null && identity(card).equals(ITM8_FIELD);
        List<String> open = byItm8
                ? List.of(web("WEBKEY", ITM8_FIELD, "^a" + card.itm8().strip().replaceFirst("^0+", "") + "{Enter}"),
                        web("WEBVALUE", EAN_FIELD, "^0*[1-9]\\d*$", PAGE_TIMEOUT_MS))
                : List.of(web("WEBKEY", EAN_FIELD, "^a" + (card.cardEan() == null ? ean : card.cardEan()) + "{Enter}"),
                        web("WEBVALUE", ITM8_FIELD, "^0*[1-9]\\d*$", PAGE_TIMEOUT_MS));
        // Karta po dodatkowym kodzie: sprawdzana po ITM8 artykułu, a nie po EAN-ie w polu.
        String cardCheck = card.itm8() == null ? web("WEBVALUE", EAN_FIELD, eanValue)
                : web("WEBVALUE", identity(card), "^0*" + card.itm8().strip().replaceFirst("^0+", "") + "$");
        if (card.remove()) {
            return remove(card, open, cardCheck, eanValue, suffix);
        }
        if (card.textsOnly()) {
            return textsOnly(card, open, cardCheck, eanValue);
        }
        List<String> out = new ArrayList<>(open);
        out.addAll(List.of(
                cardCheck,
                // Jednostka miary karty inna niż kg: kg i zapis karty, zanim makro wejdzie w EAN-y.
                web("WEBIFVALUE", CARD_UNIT, "^(?!\\s*0*" + KG_UNIT + "\\s*$)", unitKg, 500),
                web("WEBKEY", CARD_UNIT, "^a" + KG_UNIT + "{Tab}"),
                web("WEBVALUE", CARD_UNIT, "^0*" + KG_UNIT + "$"),
                web("WEBCLICK", CARD_APPROVE),
                "WEBDIALOG|" + DIALOG + "|" + CARD_CONFIRM_TEXT + "|Oui|" + CARD_DIALOG_TIMEOUT_MS,
                "SLEEP|" + AFTER_CONFIRM_MS,
                web("WEBVALUE", ITM8_FIELD, "^0*[1-9]\\d*$", PAGE_TIMEOUT_MS),
                web("WEBVALUE", CARD_UNIT, "^0*" + KG_UNIT + "$", PAGE_TIMEOUT_MS),
                "LABEL|" + unitKg,
                web("WEBWAIT", EAN_CODES, "", PAGE_TIMEOUT_MS),
                web("WEBCLICK", EAN_CODES)));
        out.addAll(openRow(ean, eanValue));
        if (card.replace()) {
            String noOldPlu = "bez-starego-plu" + suffix;
            out.add(web("WEBIFVALUE", PLU_FIELD, "^0*[1-9]\\d{0,3}$", noOldPlu, 1000));
            out.addAll(deletePlu(ean, eanValue));
            out.addAll(newPlu(card, ean, eanValue, true));
            out.add("WEBGOTO|" + end);
            // Np. ponowione makro, które zdążyło usunąć stary kod: nowy zakłada się jak zwykle.
            out.add("LABEL|" + noOldPlu);
        }
        // Kod PLU zapamiętany od razu: po zapisie Mercalys czyści szczegóły wiersza. REPORT = odczyt wraca w wyniku
        // makra na serwer (telefon pokazuje kod PLU; RetiloDo sprzed 1.05 ignoruje ten argument).
        out.add(web("WEBREAD", PLU_FIELD, "PLU", "^(\\d{1,4})?$", PAGE_TIMEOUT_MS, REPORT));
        out.add(web("WEBIFVALUE", PLU_FIELD, "^0?$", hasPlu, 500));

        out.addAll(newPlu(card, ean, eanValue, false));
        out.add("WEBGOTO|" + end);

        // Kod PLU już jest: zapis jednostki i typu, potem Karta PLU.
        out.add("LABEL|" + hasPlu);
        out.addAll(unitAndType());
        out.addAll(saveEan());
        out.addAll(pluCard(card, ean, eanValue, false));
        out.add(web("WEBCLICK", BACK));

        out.addAll(List.of(
                "LABEL|" + end,
                web("WEBWAIT", RESET, "", PAGE_TIMEOUT_MS),
                web("WEBCLICK", RESET),
                web("WEBVALUE", EAN_FIELD, "^$", PAGE_TIMEOUT_MS)));
        return out;
    }

    /**
     * Sama Karta PLU kodu, który ma już PLU: karta artykułu, „Kod EAN13”, wiersz, numer PLU (odczyt do wyniku; bez
     * numeru makro staje, zanim coś zmieni), „Karta PLU” z nowymi tekstami, Powrót, Powrót, ZER. Jednostki karty
     * i wiersza ani typu PLU nie rusza.
     */
    private static List<String> textsOnly(Card card, List<String> open, String cardCheck, String eanValue) {
        List<String> out = new ArrayList<>(List.of("# Zmiana Karty PLU (bez nowego kodu)"));
        out.addAll(open);
        out.addAll(List.of(
                cardCheck,
                web("WEBWAIT", EAN_CODES, "", PAGE_TIMEOUT_MS),
                web("WEBCLICK", EAN_CODES)));
        out.addAll(openRow(card.ean(), eanValue));
        out.add(web("WEBREAD", PLU_FIELD, "PLU", "^(\\d{1,4})?$", PAGE_TIMEOUT_MS, REPORT));
        // Bez kodu PLU na wierszu nie ma czego zmieniać: makro staje (nowy kod zakłada zwykłe zlecenie).
        out.add(web("WEBVALUE", PLU_FIELD, "^0*[1-9]\\d{0,3}$"));
        out.addAll(pluCard(card, card.ean(), eanValue, false));
        out.addAll(List.of(
                web("WEBCLICK", BACK),
                web("WEBWAIT", RESET, "", PAGE_TIMEOUT_MS),
                web("WEBCLICK", RESET),
                web("WEBVALUE", EAN_FIELD, "^$", PAGE_TIMEOUT_MS)));
        return out;
    }

    /**
     * Teksty Karty PLU odczytane, a potem „Usuń PLU” i „Usunięcie kodu PLU waga N. Czy potwierdzasz?” = Tak (jak
     * w {@link PluPriorityMacro}); pola PLU czyszczą się od razu, bez Zatwierdź.
     */
    private static List<String> deletePlu(String ean, String eanValue) {
        List<String> out = new ArrayList<>();
        out.add("# Stary kod PLU: teksty i usunięcie");
        out.add(web("WEBREAD", PLU_FIELD, OLD_PLU, "^\\d{1,4}$", PAGE_TIMEOUT_MS));
        out.add(web("WEBCLICK", PLU_CARD));
        out.add(web("WEBWAIT", COMPOSITION, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBVALUE", PLU_CARD_EAN, eanValue, PAGE_TIMEOUT_MS));
        out.add(web("WEBREAD", COMPOSITION, OLD_COMPOSITION, ANY_TEXT, PAGE_TIMEOUT_MS));
        out.add(web("WEBREAD", PRODUCER, OLD_PRODUCER, ANY_TEXT, PAGE_TIMEOUT_MS));
        out.add(web("WEBREAD", STORAGE, OLD_STORAGE, ANY_TEXT, PAGE_TIMEOUT_MS));
        out.add(web("WEBREAD", SHELF_LIFE, OLD_SHELF_LIFE, "^\\s*\\d*\\s*$", PAGE_TIMEOUT_MS));
        out.add(web("WEBCLICK", BACK));
        out.add("WEBDIALOG|" + DIALOG + "|" + KEEP_TEXT + "|Non|" + AFTER_CONFIRM_MS);
        out.addAll(openRow(ean, eanValue));
        out.add(web("WEBVALUE", PLU_FIELD, "^0*%" + OLD_PLU + "%$"));
        out.addAll(clickDelete());
        // Wiersz jeszcze raz: nowy kod zaczyna od wczytanych szczegółów.
        out.addAll(openRow(ean, eanValue));
        return out;
    }

    private static List<String> clickDelete() {
        return List.of(
                web("WEBCLICK", DELETE_PLU),
                web("WEBWAIT", DIALOG, "Oui", DELETE_QUESTION, PAGE_TIMEOUT_MS),
                web("WEBCLICK", DIALOG, "Oui"),
                "SLEEP|" + AFTER_CONFIRM_MS,
                web("WEBVALUE", PLU_FIELD, "^0?$", PAGE_TIMEOUT_MS));
    }

    /**
     * Samo usunięcie kodu PLU: karta artykułu, „Kod EAN13”, wiersz, „Usuń PLU”, Powrót, ZER. Kod wagi i jednostka
     * zostają. Wiersz bez kodu PLU (usunięty już ręcznie) to też koniec z powodzeniem.
     */
    private static List<String> remove(Card card, List<String> open, String cardCheck, String eanValue, String suffix) {
        String gone = "bez-plu" + suffix;
        List<String> out = new ArrayList<>(List.of("# Usunięcie kodu PLU (bez nowego)"));
        out.addAll(open);
        out.addAll(List.of(
                cardCheck,
                web("WEBWAIT", EAN_CODES, "", PAGE_TIMEOUT_MS),
                web("WEBCLICK", EAN_CODES)));
        out.addAll(openRow(card.ean(), eanValue));
        out.add(web("WEBIFVALUE", PLU_FIELD, "^0*[1-9]\\d{0,3}$", gone, 1000));
        out.addAll(clickDelete());
        out.addAll(List.of(
                "LABEL|" + gone,
                web("WEBCLICK", BACK),
                "WEBDIALOG|" + DIALOG + "|" + KEEP_TEXT + "|Non|" + AFTER_CONFIRM_MS,
                web("WEBWAIT", RESET, "", PAGE_TIMEOUT_MS),
                web("WEBCLICK", RESET),
                web("WEBVALUE", EAN_FIELD, "^$", PAGE_TIMEOUT_MS)));
        return out;
    }

    /** Pole, po którym poznaje się kartę: artykuł sprzed raportu kartoteki nie ma u nas ITM8, więc jego EAN. */
    private static String identity(Card card) {
        return PendingProduct.isPending(card.itm8(), card.cardEan()) ? EAN_FIELD : ITM8_FIELD;
    }

    /** Nowy kod PLU z sekcji wagi, Karta PLU, tekst dowolny i format etykiety; kończy na karcie artykułu. */
    private static List<String> newPlu(Card card, String ean, String eanValue, boolean copyCard) {
        List<String> out = new ArrayList<>();
        // Sekcja (nadaje numer klawisza wagi), kod PLU, dopiero potem typ PLU (typ bez kodu PLU Mercalys odrzuca
        // komunikatem „uzupełnij kod PLU”).
        out.add("# Nowy kod PLU, sekcja wagi " + card.section());
        out.addAll(unit());
        out.add(web("WEBKEY", SECTION, "^a" + card.section() + "{Tab}"));
        out.add(web("WEBREAD", SCALE_KEY, "PLU", "^[1-9]\\d{0,3}$", SCALE_KEY_TIMEOUT_MS, REPORT));
        out.add(web("WEBKEY", PLU_FIELD, "^a" + PLU + "{Tab}"));
        out.add(web("WEBVALUE", PLU_FIELD, "^" + PLU + "$"));
        out.addAll(type());
        out.addAll(saveEan());
        out.addAll(pluCard(card, ean, eanValue, copyCard));
        out.addAll(List.of(
                web("WEBCLICK", BACK),
                web("WEBWAIT", FREE_TEXT, "", PAGE_TIMEOUT_MS),
                web("WEBCLICK", FREE_TEXT),
                web("WEBWAIT", COMMENT, "", PAGE_TIMEOUT_MS),
                web("WEBSET", COMMENT, "KOD: " + PLU, PAGE_TIMEOUT_MS),
                web("WEBVALUE", COMMENT, "^KOD: " + PLU + "$"),
                web("WEBCLICK", FREE_TEXT_APPROVE),
                web("WEBWAIT", DIALOG, "Oui", KEEP_TEXT, PAGE_TIMEOUT_MS),
                web("WEBCLICK", DIALOG, "Oui"),
                "SLEEP|" + AFTER_CONFIRM_MS,
                web("WEBCLICK", BACK),
                web("WEBWAIT", LABEL_FORMAT, "", PAGE_TIMEOUT_MS),
                card.itm8() == null ? web("WEBVALUE", EAN_FIELD, "^" + ean + "$", PAGE_TIMEOUT_MS)
                        : web("WEBVALUE", identity(card), "^0*" + card.itm8().strip().replaceFirst("^0+", "") + "$",
                                PAGE_TIMEOUT_MS)));
        if (card.labelFormat() != null && !card.labelFormat().isBlank()) {
            out.addAll(List.of(
                    web("WEBKEY", LABEL_FORMAT, "^a" + card.labelFormat() + "{Tab}"),
                    web("WEBVALUE", LABEL_FORMAT, "^" + card.labelFormat() + "$"),
                    web("WEBCLICK", CARD_APPROVE),
                    "WEBDIALOG|" + DIALOG + "|" + CARD_CONFIRM_TEXT + "|Oui|" + CARD_DIALOG_TIMEOUT_MS,
                    "SLEEP|" + AFTER_CONFIRM_MS));
        }
        return out;
    }

    private static List<String> openRow(String ean, String eanValue) {
        return List.of(
                web("WEBWAIT", EAN_DETAIL, "", PAGE_TIMEOUT_MS),
                web("WEBDBLROW", GRID, ean, PAGE_TIMEOUT_MS),
                web("WEBVALUE", EAN_DETAIL, eanValue, PAGE_TIMEOUT_MS));
    }

    private static List<String> unitAndType() {
        List<String> out = new ArrayList<>(unit());
        out.addAll(type());
        return out;
    }

    private static List<String> unit() {
        return List.of(
                web("WEBKEY", EAN_UNIT, "^a" + KG_UNIT + "{Tab}"),
                web("WEBVALUE", EAN_UNIT, "^0*" + KG_UNIT + "$"));
    }

    private static List<String> type() {
        return List.of(
                web("WEBKEY", PLU_TYPE, "^a" + WEIGHED_PLU_TYPE + "{Tab}"),
                web("WEBVALUE", PLU_TYPE, "^" + WEIGHED_PLU_TYPE + "$"));
    }

    /** Zatwierdź na liście EAN-ów; jednostka i typ sprawdzone tuż przed (sekcja wagi odświeża stronę). */
    private static List<String> saveEan() {
        return List.of(
                web("WEBVALUE", EAN_UNIT, "^0*" + KG_UNIT + "$"),
                web("WEBVALUE", PLU_TYPE, "^" + WEIGHED_PLU_TYPE + "$"),
                web("WEBCLICK", EAN_APPROVE),
                web("WEBWAIT", DIALOG, "Oui", KEEP_TEXT, PAGE_TIMEOUT_MS),
                web("WEBCLICK", DIALOG, "Oui"),
                "SLEEP|" + AFTER_CONFIRM_MS);
    }

    /** Po zapisie szczegóły wiersza są puste: wiersz jeszcze raz, „Karta PLU”, teksty, Zatwierdź, Tak, Powrót. */
    private static List<String> pluCard(Card card, String ean, String eanValue, boolean copyOld) {
        List<String> out = new ArrayList<>(openRow(ean, eanValue));
        out.add(web("WEBCLICK", PLU_CARD));
        out.add(web("WEBWAIT", COMPOSITION, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBVALUE", PLU_CARD_EAN, eanValue, PAGE_TIMEOUT_MS));
        set(out, COMPOSITION, card.composition(), copyOld, OLD_COMPOSITION, card.clear().contains(PluCardField.COMPOSITION));
        set(out, PRODUCER, card.producer(), copyOld, OLD_PRODUCER, card.clear().contains(PluCardField.PRODUCER));
        set(out, STORAGE, card.storage(), copyOld, OLD_STORAGE, card.clear().contains(PluCardField.STORAGE));
        if (card.shelfLifeDays() != null) {
            out.add(web("WEBKEY", SHELF_LIFE, "^a" + card.shelfLifeDays()));
            out.add(web("WEBVALUE", SHELF_LIFE, "^" + card.shelfLifeDays() + "$"));
        } else if (card.clear().contains(PluCardField.SHELF_LIFE)) {
            out.addAll(cleared(SHELF_LIFE));
        } else if (copyOld) {
            out.add(web("WEBSET", SHELF_LIFE, "%" + OLD_SHELF_LIFE + "%", PAGE_TIMEOUT_MS));
        }
        out.addAll(List.of(
                web("WEBCLICK", PLU_CARD_APPROVE),
                web("WEBWAIT", DIALOG, "Oui", KEEP_TEXT, PAGE_TIMEOUT_MS),
                web("WEBCLICK", DIALOG, "Oui"),
                "SLEEP|" + AFTER_CONFIRM_MS,
                web("WEBCLICK", BACK),
                web("WEBWAIT", EAN_DETAIL, "", PAGE_TIMEOUT_MS)));
        return out;
    }

    /** Puste pole; Mercalys w polu z liczbą może pokazać zero. */
    private static List<String> cleared(String field) {
        return List.of(web("WEBSET", field, "", PAGE_TIMEOUT_MS), web("WEBVALUE", field, "^\\s*0*\\s*$"));
    }

    /** Nowy tekst, puste pole ({@code clear}) albo tekst odczytany ze starej Karty PLU ({@code copyOld}). */
    private static void set(List<String> out, String field, String text, boolean copyOld, String oldText,
            boolean clear) {
        if (text != null && !text.isBlank()) {
            out.add(web("WEBSET", field, text.replace("|", " "), PAGE_TIMEOUT_MS));
        } else if (clear) {
            out.addAll(cleared(field));
        } else if (copyOld) {
            out.add(web("WEBSET", field, "%" + oldText + "%", PAGE_TIMEOUT_MS));
        }
    }

    /** Linia polecenia na oknie Mercalys (pierwszy argument „okno” = Mercalys, chyba że to okno pytania). */
    private static String web(String command, Object... args) {
        StringBuilder line = new StringBuilder(command);
        boolean dialog = args.length > 0 && DIALOG.equals(args[0]);
        if (!dialog) {
            line.append('|').append(WINDOW);
        }
        for (Object arg : args) {
            line.append('|').append(arg);
        }
        return line.toString();
    }
}
