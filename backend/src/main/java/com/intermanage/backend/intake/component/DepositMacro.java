package com.intermanage.backend.intake.component;

import java.util.ArrayList;
import java.util.List;

import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Kaucje artykułów dostawy w Mercalys, składane przez serwer: te same kroki co makro „Kaucja” z Wprowadzania danych
 * ({@code buildDepositMacro} we froncie). Dla każdego EAN-u Karta Artykułu, EAN i Enter (ITM8 musi się wczytać, więc
 * nowe artykuły najpierw z pliku CADBEZP), kod z listy opakowań zwrotnych w polu „Kaucja”, Zatwierdź (pytanie
 * opcjonalne) i ZER.; artykuł z tym kodem nie jest zapisywany. Na końcu chowa Mercalys.
 */
public final class DepositMacro {

    private static final String WINDOW = "Mercalys";
    private static final String DIALOG = "Les Mousquetaires";
    private static final int PAGE_TIMEOUT_MS = 30000;
    private static final int AFTER_CONFIRM_MS = 1500;
    private static final int CARD_DIALOG_TIMEOUT_MS = 3000;

    private static final String ARTICLE_TAB = "mnTp_ARTICLE";
    private static final String ARTICLE_MENU = "mnTv_ARTICLE_ar-e001_FicheArticle";
    private static final String EAN_FIELD = "txtZ4_CodeEAN_TxtBox";
    private static final String ITM8_FIELD = "txtZ1_CodeITM_TxtBox";
    /** „Kaucja :” na karcie artykułu: kod z listy opakowań zwrotnych (np. 70 puszka, 80 PET). */
    private static final String DEPOSIT_FIELD = "lstZ45_Consigne_TxtBox";
    private static final String CARD_APPROVE = "btnB6_Valider_LnkBouton";
    private static final String RESET = "btnB2_RAZ_LnkBouton";
    private static final String CARD_CONFIRM_TEXT = "zachowa;Utworzy";

    /** Artykuł (po EAN-ie) i kod kaucji. */
    public record Item(String ean, short deposit) {
    }

    private DepositMacro() {
    }

    public static String build(List<Item> items) {
        List<String> out = new ArrayList<>(List.of(
                "# Kaucje: " + items.size(),
                ReportSaveMacro.OPEN_LINE,
                web("WEBENSURE", ARTICLE_MENU, ARTICLE_TAB),
                web("WEBCLICK", ARTICLE_MENU)));
        for (int index = 0; index < items.size(); index++) {
            Item item = items.get(index);
            String ean = item.ean();
            String code = String.valueOf(item.deposit());
            String hasDeposit = "kaucja-jest-" + (index + 1);
            out.addAll(List.of(
                    "# " + (index + 1) + "/" + items.size() + ": EAN " + ean + ", kaucja " + code,
                    web("WEBWAIT", EAN_FIELD, "", PAGE_TIMEOUT_MS),
                    web("WEBKEY", EAN_FIELD, "^a" + ean + "{Enter}"),
                    web("WEBVALUE", ITM8_FIELD, "^0*[1-9]\\d*$", PAGE_TIMEOUT_MS),
                    web("WEBVALUE", EAN_FIELD, "^0*" + ean.replaceFirst("^0+", "") + "$"),
                    // Ten sam kod już jest: bez zapisu karty.
                    web("WEBIFVALUE", DEPOSIT_FIELD, "^(?!\\s*0*" + code + "\\s*$)", hasDeposit, 500),
                    web("WEBKEY", DEPOSIT_FIELD, "^a" + code + "{Tab}"),
                    web("WEBVALUE", DEPOSIT_FIELD, "^0*" + code + "$"),
                    web("WEBCLICK", CARD_APPROVE),
                    "WEBDIALOG|" + DIALOG + "|" + CARD_CONFIRM_TEXT + "|Oui|" + CARD_DIALOG_TIMEOUT_MS,
                    "SLEEP|" + AFTER_CONFIRM_MS,
                    web("WEBVALUE", ITM8_FIELD, "^0*[1-9]\\d*$", PAGE_TIMEOUT_MS),
                    web("WEBVALUE", DEPOSIT_FIELD, "^0*" + code + "$", PAGE_TIMEOUT_MS),
                    "LABEL|" + hasDeposit,
                    web("WEBWAIT", RESET, "", PAGE_TIMEOUT_MS),
                    web("WEBCLICK", RESET),
                    web("WEBVALUE", EAN_FIELD, "^$", PAGE_TIMEOUT_MS),
                    web("WEBVALUE", ITM8_FIELD, "^0*$", PAGE_TIMEOUT_MS)));
        }
        out.add("WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
    }

    private static String web(String command, Object... args) {
        StringBuilder line = new StringBuilder(command).append('|').append(WINDOW);
        for (Object arg : args) {
            line.append('|').append(arg);
        }
        return line.toString();
    }
}
