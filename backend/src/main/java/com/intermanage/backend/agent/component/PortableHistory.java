package com.intermanage.backend.agent.component;

import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Historia przenośnego otwarta w Mercalys: inwentaryzacja zostawia ją celowo, żeby następna lista ruszyła od razu, a
 * zostaje też po makrze przerwanym w połowie. Pierwszy klik w menu tylko zamyka jej panel, więc makro od menu stawało
 * (28.12.2026, 10024: protokół po inwentaryzacji). Każde makro z serwera poza inwentaryzacją zaczyna więc od sprawdzenia
 * i przy otwartej historii wchodzi w Artykuł dwa razy; bez niej kosztuje to {@value #SEEN_TIMEOUT_MS} ms.
 */
public final class PortableHistory {

    /** „Wróć” z historii: widać go tylko przy otwartym panelu. */
    private static final String BACK = "btnRetourHisto_LnkBouton";
    private static final String ARTICLE_TAB = "mnTp_ARTICLE";
    private static final String ARTICLE_CARD = "mnTv_ARTICLE_ar-e001_FicheArticle";
    private static final String CLOSED = "historia-zamknieta";
    private static final int SEEN_TIMEOUT_MS = 700;
    private static final int MENU_TIMEOUT_MS = 5000;
    private static final int AFTER_CLICK_SLEEP_MS = 1500;
    private static final String OPEN = ReportSaveMacro.OPEN_LINE + "\r\n";
    private static final String LEAVE = seen(BACK, SEEN_TIMEOUT_MS)
            + click(ARTICLE_TAB) + click(ARTICLE_TAB) + click(ARTICLE_CARD) + click(ARTICLE_CARD)
            + "LABEL|" + CLOSED + "\r\n";

    private PortableHistory() {
    }

    /** Makro z wyjściem z historii zaraz po otwarciu Mercalys; bez otwarcia Mercalys zostaje bez zmian. */
    public static String leaveFirst(String macro) {
        int open = macro.indexOf(OPEN);
        if (open < 0) {
            return macro;
        }
        int after = open + OPEN.length();
        return macro.substring(0, after) + LEAVE + macro.substring(after);
    }

    private static String seen(String element, int timeoutMs) {
        return "WEBIFSEEN|Mercalys|" + element + "|" + CLOSED + "|" + timeoutMs + "\r\n";
    }

    /** Bez elementu makro idzie dalej od swojego menu, a nie staje na samym wychodzeniu. */
    private static String click(String element) {
        return seen(element, MENU_TIMEOUT_MS) + "WEBCLICK|Mercalys|" + element + "\r\nSLEEP|" + AFTER_CLICK_SLEEP_MS
                + "\r\n";
    }
}
