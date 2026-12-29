package com.intermanage.backend.agent.component;

import java.util.List;

/**
 * Pusta Karta Artykułu na początku makra. Mercalys potrafi pokazać kartę artykułu, na którym ktoś skończył. Makro, które
 * wpisuje ITM8 w taką kartę, od razu widzi w polu swój numer i EAN poprzedniego artykułu, więc uznaje kartę za wczytaną
 * i zmienia nie ten artykuł (29.12.2026, 10023: zmiana ceny weszła w inny artykuł). Po pustej nazwie dopiero wpisana
 * nazwa znaczy, że karta jest wczytana.
 */
public final class ArticleCard {

    public static final String NAME = "txtZ6_Libelle_TxtBox";
    private static final String TAB = "mnTp_ARTICLE";
    private static final String MENU = "mnTv_ARTICLE_ar-e001_FicheArticle";
    private static final String RESET = "btnB2_RAZ_LnkBouton";
    private static final String EMPTY = "karta-pusta";
    private static final int PAGE_TIMEOUT_MS = 30000;
    /** Po kliknięciu w menu chwilę widać jeszcze poprzednią stronę. */
    private static final int AFTER_CLICK_MS = 1500;

    private ArticleCard() {
    }

    /** Menu Artykuł → Karta Artykułu i ZER., gdy karta nie jest pusta. */
    public static List<String> openEmpty() {
        return List.of(
                "WEBENSURE|Mercalys|" + MENU + "|" + TAB,
                "WEBCLICK|Mercalys|" + MENU,
                "SLEEP|" + AFTER_CLICK_MS,
                "WEBWAIT|Mercalys|" + NAME + "||" + PAGE_TIMEOUT_MS,
                "WEBIFVALUE|Mercalys|" + NAME + "|\\S|" + EMPTY + "|" + AFTER_CLICK_MS,
                "WEBCLICK|Mercalys|" + RESET,
                "WEBDIALOG|Les Mousquetaires|zachowa;zapis|Non|" + AFTER_CLICK_MS,
                "LABEL|" + EMPTY,
                "WEBVALUE|Mercalys|" + NAME + "|^\\s*$|" + PAGE_TIMEOUT_MS);
    }
}
