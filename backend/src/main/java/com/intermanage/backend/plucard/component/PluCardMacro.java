package com.intermanage.backend.plucard.component;

import java.util.ArrayList;
import java.util.List;

import com.intermanage.backend.importguide.component.ReportSaveMacro;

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
    private static final String KEEP_TEXT = "zachowa";
    private static final String CARD_CONFIRM_TEXT = "zachowa;Utworzy";

    /**
     * Co wpisać: teksty już oczyszczone ({@link PluText}); {@code null} = pole bez zmian. {@code ean}: kod wagi, na
     * którego wierszu powstaje PLU. {@code cardEan} i {@code itm8}: gdy kod wagi jest dodatkowym kodem artykułu (kod
     * PLU na prośbę z asystenta), karta otwiera się po EAN-ie z kartoteki i sprawdza po ITM8, bo karta otwarta po
     * dodatkowym kodzie pokazuje kod priorytetowy; puste = karta po {@code ean}.
     */
    public record Card(String ean, String name, String composition, String producer, String storage,
            Integer shelfLifeDays, String section, String labelFormat, String cardEan, String itm8) {

        public Card(String ean, String name, String composition, String producer, String storage,
                Integer shelfLifeDays, String section, String labelFormat) {
            this(ean, name, composition, producer, storage, shelfLifeDays, section, labelFormat, null, null);
        }
    }

    private PluCardMacro() {
    }

    public static String build(Card card) {
        String ean = card.ean();
        String eanValue = "^0*" + ean.replaceFirst("^0+", "") + "$";
        String open = card.cardEan() == null ? ean : card.cardEan();
        // Karta po dodatkowym kodzie: sprawdzana po ITM8 artykułu, a nie po EAN-ie w polu.
        String cardCheck = card.itm8() == null ? web("WEBVALUE", EAN_FIELD, eanValue)
                : web("WEBVALUE", ITM8_FIELD, "^0*" + card.itm8().strip().replaceFirst("^0+", "") + "$");
        List<String> out = new ArrayList<>(List.of(
                "# Karta PLU: " + card.name() + " (" + ean + ")",
                ReportSaveMacro.OPEN_LINE,
                web("WEBENSURE", ARTICLE_MENU, ARTICLE_TAB),
                web("WEBCLICK", ARTICLE_MENU),
                web("WEBWAIT", EAN_FIELD, "", PAGE_TIMEOUT_MS),
                web("WEBKEY", EAN_FIELD, "^a" + open + "{Enter}"),
                web("WEBVALUE", ITM8_FIELD, "^0*[1-9]\\d*$", PAGE_TIMEOUT_MS),
                cardCheck,
                // Jednostka miary karty inna niż kg: kg i zapis karty, zanim makro wejdzie w EAN-y.
                web("WEBIFVALUE", CARD_UNIT, "^(?!\\s*0*" + KG_UNIT + "\\s*$)", "jednostka-kg", 500),
                web("WEBKEY", CARD_UNIT, "^a" + KG_UNIT + "{Tab}"),
                web("WEBVALUE", CARD_UNIT, "^0*" + KG_UNIT + "$"),
                web("WEBCLICK", CARD_APPROVE),
                "WEBDIALOG|" + DIALOG + "|" + CARD_CONFIRM_TEXT + "|Oui|" + CARD_DIALOG_TIMEOUT_MS,
                "SLEEP|" + AFTER_CONFIRM_MS,
                web("WEBVALUE", ITM8_FIELD, "^0*[1-9]\\d*$", PAGE_TIMEOUT_MS),
                web("WEBVALUE", CARD_UNIT, "^0*" + KG_UNIT + "$", PAGE_TIMEOUT_MS),
                "LABEL|jednostka-kg",
                web("WEBWAIT", EAN_CODES, "", PAGE_TIMEOUT_MS),
                web("WEBCLICK", EAN_CODES)));
        out.addAll(openRow(ean, eanValue));
        // Kod PLU zapamiętany od razu: po zapisie Mercalys czyści szczegóły wiersza. REPORT = odczyt wraca w wyniku
        // makra na serwer (telefon pokazuje kod PLU; RetiloDo sprzed 1.05 ignoruje ten argument).
        out.add(web("WEBREAD", PLU_FIELD, "PLU", "^(\\d{1,4})?$", PAGE_TIMEOUT_MS, REPORT));
        out.add(web("WEBIFVALUE", PLU_FIELD, "^0?$", "ma-plu", 500));

        // Bez kodu PLU: nowy z sekcji wagi. Sekcja (nadaje numer klawisza wagi), kod PLU, dopiero potem typ PLU
        // (typ bez kodu PLU Mercalys odrzuca komunikatem „uzupełnij kod PLU”).
        out.add("# Nowy kod PLU, sekcja wagi " + card.section());
        out.addAll(unit());
        out.add(web("WEBKEY", SECTION, "^a" + card.section() + "{Tab}"));
        out.add(web("WEBREAD", SCALE_KEY, "PLU", "^[1-9]\\d{0,3}$", SCALE_KEY_TIMEOUT_MS, REPORT));
        out.add(web("WEBKEY", PLU_FIELD, "^a" + PLU + "{Tab}"));
        out.add(web("WEBVALUE", PLU_FIELD, "^" + PLU + "$"));
        out.addAll(type());
        out.addAll(saveEan());
        out.addAll(pluCard(card, ean, eanValue));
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
                        : web("WEBVALUE", ITM8_FIELD, "^0*" + card.itm8().strip().replaceFirst("^0+", "") + "$",
                                PAGE_TIMEOUT_MS),
                web("WEBKEY", LABEL_FORMAT, "^a" + card.labelFormat() + "{Tab}"),
                web("WEBVALUE", LABEL_FORMAT, "^" + card.labelFormat() + "$"),
                web("WEBCLICK", CARD_APPROVE),
                "WEBDIALOG|" + DIALOG + "|" + CARD_CONFIRM_TEXT + "|Oui|" + CARD_DIALOG_TIMEOUT_MS,
                "SLEEP|" + AFTER_CONFIRM_MS,
                "WEBGOTO|koniec"));

        // Kod PLU już jest: zapis jednostki i typu, potem Karta PLU.
        out.add("LABEL|ma-plu");
        out.addAll(unitAndType());
        out.addAll(saveEan());
        out.addAll(pluCard(card, ean, eanValue));
        out.add(web("WEBCLICK", BACK));

        out.addAll(List.of(
                "LABEL|koniec",
                web("WEBWAIT", RESET, "", PAGE_TIMEOUT_MS),
                web("WEBCLICK", RESET),
                web("WEBVALUE", EAN_FIELD, "^$", PAGE_TIMEOUT_MS),
                "WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW));
        return String.join("\r\n", out) + "\r\n";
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
    private static List<String> pluCard(Card card, String ean, String eanValue) {
        List<String> out = new ArrayList<>(openRow(ean, eanValue));
        out.add(web("WEBCLICK", PLU_CARD));
        out.add(web("WEBWAIT", COMPOSITION, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBVALUE", PLU_CARD_EAN, eanValue, PAGE_TIMEOUT_MS));
        set(out, COMPOSITION, card.composition());
        set(out, PRODUCER, card.producer());
        set(out, STORAGE, card.storage());
        if (card.shelfLifeDays() != null) {
            out.add(web("WEBKEY", SHELF_LIFE, "^a" + card.shelfLifeDays()));
            out.add(web("WEBVALUE", SHELF_LIFE, "^" + card.shelfLifeDays() + "$"));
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

    private static void set(List<String> out, String field, String text) {
        if (text != null && !text.isBlank()) {
            out.add(web("WEBSET", field, text.replace("|", " "), PAGE_TIMEOUT_MS));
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
