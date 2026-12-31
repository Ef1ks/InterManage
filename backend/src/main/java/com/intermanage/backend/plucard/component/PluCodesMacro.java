package com.intermanage.backend.plucard.component;

import java.util.ArrayList;
import java.util.List;

import com.intermanage.backend.agent.component.ArticleCard;
import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Kody PLU dla nowych kodów 24 z Wprowadzania danych, składane przez serwer, żeby dało się je zlecić na komputerze
 * sklepu: te same polecenia co {@code buildPluMacro} w {@code mercalys-macro.ts}; zmiana ekranów Mercalys = zmiana w obu
 * miejscach.
 *
 * <p>Dla każdego EAN-u (krok {@code #STEP}, więc wznowienie od EAN-u, na którym makro stanęło) karta artykułu (jednostka
 * miary inna niż kg: kg i Zatwierdź; z kaucją zawsze kg, kod kaucji i Zatwierdź), „Kod EAN13”, podwójny klik w wiersz
 * z tym EAN-em, jednostka sprzedaży kg, sekcja wagi, numer klawisza wagi jako kod PLU, typ PLU, Zatwierdź, Tak. Z terminem
 * spożycia jeszcze raz wiersz, „Karta PLU”, liczba dni, Zatwierdź, Tak, Powrót. Dalej Powrót, „Tekst dowolny” z
 * „KOD: &lt;PLU&gt;” (wstawiany wprost: wpisany klawiszami zostawił 9.12.2026 w polu samo „1671”), Zatwierdź, Tak, Powrót,
 * format etykiety, Zatwierdź i ZER. Artykuł z kodem PLU nie dostaje nowego (jednostka i typ są zapisywane).
 */
public final class PluCodesMacro {

    private static final String WINDOW = "Mercalys";
    private static final String DIALOG = "Les Mousquetaires";
    private static final String GRID = "dgDetail";
    private static final int PAGE_TIMEOUT_MS = 30000;
    private static final int AFTER_CONFIRM_MS = 1500;
    private static final int CARD_DIALOG_TIMEOUT_MS = 3000;
    private static final int SCALE_KEY_TIMEOUT_MS = 15000;

    private static final String EAN_FIELD = "txtZ4_CodeEAN_TxtBox";
    private static final String ITM8_FIELD = "txtZ1_CodeITM_TxtBox";
    private static final String EAN_CODES = "lnkZ4_CodeEAN_LnkAviso";
    private static final String CARD_UNIT = "lstZ28_Unite_TxtBox";
    private static final String DEPOSIT_FIELD = "lstZ45_Consigne_TxtBox";
    private static final String EAN_DETAIL = "txtZ02_CodeEAN_TxtBox";
    private static final String EAN_UNIT = "lstZ05_Unite_TxtBox";
    private static final String PLU_TYPE = "lstZ16_TypePLU_TxtBox";
    private static final String PLU_CARD = "btnB6_FichePLU_LnkBouton";
    private static final String PLU_CARD_EAN = "txtZ03_CodeEAN_TxtBox";
    private static final String SHELF_LIFE = "txtZ10_DateLimiteConso_TxtBox";
    private static final String PLU_CARD_APPROVE = "btnB5_Valider_LnkBouton";
    private static final String SECTION = "lstZ11_SectionPLUCode_TxtBox";
    private static final String SCALE_KEY = "txeZ14_ToucheBalance_TxtBox";
    private static final String PLU_FIELD = "txtZ12_CodePLU_TxtBox";
    private static final String EAN_APPROVE = "btnB4_Valider_LnkBouton";
    private static final String FREE_TEXT = "lnkZ42_TexteLibre_LnkAviso";
    private static final String COMMENT = "txtZ1_Commentaire1_TxtBox";
    private static final String FREE_TEXT_APPROVE = "btnB2_Valider_LnkBouton";
    private static final String LABEL_FORMAT = "lstZ37_FormatEtiq_TxtBox";
    private static final String CARD_APPROVE = "btnB6_Valider_LnkBouton";
    private static final String BACK = "btnB1_Retour_LnkBouton";
    private static final String RESET = "btnB2_RAZ_LnkBouton";
    private static final String KEEP_TEXT = "zachowa";
    private static final String CARD_CONFIRM_TEXT = "zachowa;Utworzy";

    private static final String PLU = "%PLU%";
    private static final String PLU_PATTERN = "^[1-9]\\d{0,3}$";
    private static final String KG_UNIT = "2";

    /** EAN kodu 24 i kod kaucji z listy opakowań zwrotnych ({@code null} = kaucji nie zmienia). */
    public record Item(String ean, Short deposit) {
    }

    /**
     * Sekcja wagi (1, 2), format etykiety (1-2 cyfry), typ PLU (2 = na wagę, 1 = na sztuki), termin spożycia w dniach
     * ({@code null} = bez Karty PLU). {@code byPiece}: artykuł na sztuki, jednostki z karty i z kodu zostają.
     */
    public record Settings(String section, String labelFormat, String pluType, Integer shelfLifeDays,
            boolean byPiece) {
    }

    private PluCodesMacro() {
    }

    public static String build(List<Item> items, Settings settings) {
        long withDeposit = items.stream().filter(item -> item.deposit() != null).count();
        List<String> out = new ArrayList<>();
        out.add("# Kody PLU: " + items.size() + ", sekcja wagi " + settings.section() + ", format "
                + settings.labelFormat() + ", typ PLU " + settings.pluType()
                + (settings.shelfLifeDays() != null ? ", termin spożycia " + settings.shelfLifeDays() + " dni" : "")
                + (withDeposit > 0 ? ", z kaucją: " + withDeposit : ""));
        out.add(ReportSaveMacro.OPEN_LINE);
        // Z czekaniem po menu: na starej stronie pole EAN już jest, a przeładowanie w trakcie wpisywania przenosiło kursor
        // do ITM8 (31.12.2026).
        out.addAll(ArticleCard.openEmpty());
        for (int index = 0; index < items.size(); index++) {
            item(out, items.get(index), index + 1, items.size(), settings);
        }
        out.add(MacroSteps.END);
        out.add("WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
    }

    /** Nazwa kroku artykułu. */
    public static String step(String ean) {
        return "EAN " + ean;
    }

    private static void item(List<String> out, Item item, int n, int count, Settings settings) {
        String ean = item.ean();
        String hasPlu = "plu-ma-" + n;
        String typeSet = "plu-typ-" + n;
        String unitKg = "jednostka-kg-" + n;
        // Kod 12-cyfrowy Mercalys może pokazać jako EAN-13 z zerem z przodu.
        String eanValue = "^0*" + ean.replaceFirst("^0+", "") + "$";
        String type = settings.pluType();
        out.add(MacroSteps.step(step(ean)));
        out.add("# " + n + "/" + count + ": EAN " + ean + (item.deposit() != null ? ", kaucja " + item.deposit() : ""));
        out.add(web("WEBWAIT", EAN_FIELD, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBKEY", EAN_FIELD, "^a" + ean + "{Enter}"));
        // Wczytany artykuł ma ITM8; po ZER. pole jest puste, więc stara karta nie uda wczytanej.
        out.add(web("WEBVALUE", ITM8_FIELD, "^0*[1-9]\\d*$", PAGE_TIMEOUT_MS));
        out.add(web("WEBVALUE", EAN_FIELD, eanValue));
        if (item.deposit() == null && !settings.byPiece()) {
            // Jednostka miary karty inna niż kg: kg i zapis karty, zanim makro wejdzie w EAN-y. Na kg: bez zapisu.
            out.add(web("WEBIFVALUE", CARD_UNIT, "^(?!\\s*0*" + KG_UNIT + "\\s*$)", unitKg, 500));
            out.add(web("WEBKEY", CARD_UNIT, "^a" + KG_UNIT + "{Tab}"));
            out.add(web("WEBVALUE", CARD_UNIT, "^0*" + KG_UNIT + "$"));
            saveCard(out);
            out.add("LABEL|" + unitKg);
        } else if (item.deposit() != null) {
            // Z kaucją karta jest zapisywana zawsze: jednostka kg i kod kaucji w jednym Zatwierdź.
            out.add(web("WEBKEY", CARD_UNIT, "^a" + KG_UNIT + "{Tab}"));
            out.add(web("WEBVALUE", CARD_UNIT, "^0*" + KG_UNIT + "$"));
            out.add(web("WEBKEY", DEPOSIT_FIELD, "^a" + item.deposit() + "{Tab}"));
            out.add(web("WEBVALUE", DEPOSIT_FIELD, "^0*" + item.deposit() + "$"));
            saveCard(out);
            out.add(web("WEBVALUE", DEPOSIT_FIELD, "^0*" + item.deposit() + "$", PAGE_TIMEOUT_MS));
        }
        out.add(web("WEBWAIT", EAN_CODES, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBCLICK", EAN_CODES));
        openEanRow(out, ean, eanValue);
        // Kod PLU już jest: zapamiętany od razu (po zapisie Mercalys czyści szczegóły wiersza), bez nowej sekcji.
        out.add(web("WEBREAD", PLU_FIELD, "PLU", "^(\\d{1,4})?$", PAGE_TIMEOUT_MS));
        if (!settings.byPiece()) {
            out.add(web("WEBKEY", EAN_UNIT, "^a" + KG_UNIT + "{Tab}"));
            out.add(web("WEBVALUE", EAN_UNIT, "^0*" + KG_UNIT + "$"));
        }
        out.add(web("WEBIFVALUE", PLU_FIELD, "^0?$", hasPlu, 500));
        // Nowy kod: sekcja wagi (nadaje numer klawisza), kod PLU, dopiero potem typ PLU (typ bez kodu PLU Mercalys
        // odrzuca komunikatem „uzupełnij kod PLU”).
        out.add(web("WEBKEY", SECTION, "^a" + settings.section() + "{Tab}"));
        out.add(web("WEBREAD", SCALE_KEY, "PLU", PLU_PATTERN, SCALE_KEY_TIMEOUT_MS));
        out.add(web("WEBKEY", PLU_FIELD, "^a" + PLU + "{Tab}"));
        out.add(web("WEBVALUE", PLU_FIELD, "^" + PLU + "$"));
        out.add(web("WEBKEY", PLU_TYPE, "^a" + type + "{Tab}"));
        out.add(web("WEBVALUE", PLU_TYPE, "^" + type + "$"));
        out.add("WEBGOTO|" + typeSet);
        out.add("LABEL|" + hasPlu);
        out.add(web("WEBKEY", PLU_TYPE, "^a" + type + "{Tab}"));
        out.add(web("WEBVALUE", PLU_TYPE, "^" + type + "$"));
        out.add("LABEL|" + typeSet);
        // Sekcja wagi odświeża stronę: jednostka i typ sprawdzone jeszcze raz tuż przed zapisem.
        if (!settings.byPiece()) {
            out.add(web("WEBVALUE", EAN_UNIT, "^0*" + KG_UNIT + "$"));
        }
        out.add(web("WEBVALUE", PLU_TYPE, "^" + type + "$"));
        out.add(web("WEBCLICK", EAN_APPROVE));
        out.add(dialogWait());
        out.add("WEBCLICK|" + DIALOG + "|Oui");
        out.add("SLEEP|" + AFTER_CONFIRM_MS);
        if (settings.shelfLifeDays() != null) {
            String days = String.valueOf(settings.shelfLifeDays());
            openEanRow(out, ean, eanValue);
            out.add(web("WEBCLICK", PLU_CARD));
            out.add(web("WEBWAIT", SHELF_LIFE, "", PAGE_TIMEOUT_MS));
            out.add(web("WEBVALUE", PLU_CARD_EAN, eanValue, PAGE_TIMEOUT_MS));
            out.add(web("WEBKEY", SHELF_LIFE, "^a" + days));
            out.add(web("WEBVALUE", SHELF_LIFE, "^" + days + "$"));
            out.add(web("WEBCLICK", PLU_CARD_APPROVE));
            out.add(dialogWait());
            out.add("WEBCLICK|" + DIALOG + "|Oui");
            out.add("SLEEP|" + AFTER_CONFIRM_MS);
            out.add(web("WEBCLICK", BACK));
            out.add(web("WEBWAIT", EAN_DETAIL, "", PAGE_TIMEOUT_MS));
        }
        out.add(web("WEBCLICK", BACK));
        out.add(web("WEBWAIT", FREE_TEXT, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBCLICK", FREE_TEXT));
        out.add(web("WEBWAIT", COMMENT, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBSET", COMMENT, "KOD: " + PLU, PAGE_TIMEOUT_MS));
        out.add(web("WEBVALUE", COMMENT, "^KOD: " + PLU + "$"));
        out.add(web("WEBCLICK", FREE_TEXT_APPROVE));
        out.add(dialogWait());
        out.add("WEBCLICK|" + DIALOG + "|Oui");
        out.add("SLEEP|" + AFTER_CONFIRM_MS);
        out.add(web("WEBCLICK", BACK));
        out.add(web("WEBWAIT", LABEL_FORMAT, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBVALUE", EAN_FIELD, "^" + ean + "$", PAGE_TIMEOUT_MS));
        out.add(web("WEBKEY", LABEL_FORMAT, "^a" + settings.labelFormat() + "{Tab}"));
        out.add(web("WEBVALUE", LABEL_FORMAT, "^" + settings.labelFormat() + "$"));
        out.add(web("WEBCLICK", CARD_APPROVE));
        out.add("WEBDIALOG|" + DIALOG + "|" + CARD_CONFIRM_TEXT + "|Oui|" + CARD_DIALOG_TIMEOUT_MS);
        out.add("SLEEP|" + AFTER_CONFIRM_MS);
        out.add(web("WEBWAIT", RESET, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBCLICK", RESET));
        // Pusta karta: kolejny EAN nie trafi w stary artykuł, a jego ITM8 nie uda wczytanego.
        out.add(web("WEBVALUE", EAN_FIELD, "^$", PAGE_TIMEOUT_MS));
        out.add(web("WEBVALUE", ITM8_FIELD, "^0*$", PAGE_TIMEOUT_MS));
    }

    private static void saveCard(List<String> out) {
        out.add(web("WEBCLICK", CARD_APPROVE));
        out.add("WEBDIALOG|" + DIALOG + "|" + CARD_CONFIRM_TEXT + "|Oui|" + CARD_DIALOG_TIMEOUT_MS);
        out.add("SLEEP|" + AFTER_CONFIRM_MS);
        out.add(web("WEBVALUE", ITM8_FIELD, "^0*[1-9]\\d*$", PAGE_TIMEOUT_MS));
        out.add(web("WEBVALUE", CARD_UNIT, "^0*" + KG_UNIT + "$", PAGE_TIMEOUT_MS));
    }

    private static void openEanRow(List<String> out, String ean, String eanValue) {
        out.add(web("WEBWAIT", EAN_DETAIL, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBDBLROW", GRID, ean, PAGE_TIMEOUT_MS));
        out.add(web("WEBVALUE", EAN_DETAIL, eanValue, PAGE_TIMEOUT_MS));
    }

    private static String dialogWait() {
        return "WEBWAIT|" + DIALOG + "|Oui|" + KEEP_TEXT + "|" + PAGE_TIMEOUT_MS;
    }

    private static String web(String command, Object... args) {
        StringBuilder line = new StringBuilder(command).append('|').append(WINDOW);
        for (Object arg : args) {
            line.append('|').append(arg);
        }
        return line.toString();
    }
}
