package com.intermanage.backend.agent.component;

import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Historia przenośnego otwarta w Mercalys: inwentaryzacja zostawia ją celowo, żeby następna lista ruszyła od razu, a
 * zostaje też po protokole i zmianie cen przerwanych w połowie. Pierwszy klik w menu tylko zamyka jej panel, więc makro
 * od menu stawało (28.12.2026, 10024: protokół po inwentaryzacji).
 *
 * <p>Wychodzi każde makro poza inwentaryzacją, bez sprawdzania, czy historia jest otwarta: na ekranie jej nie widać,
 * a poprzednie zlecenie serwera nic nie mówi o makrach ze schowka i z aktualizacji przy starcie komputera (29.12.2026:
 * „Zamknij faktury”). Makra ze schowka dostają te same linie z {@code mercalysOpenLine} ({@code mercalys-login.ts});
 * zmiana tutaj = zmiana w obu miejscach.
 */
public final class PortableHistory {

    private static final String ARTICLE_TAB = "mnTp_ARTICLE";
    private static final String ARTICLE_CARD = "mnTv_ARTICLE_ar-e001_FicheArticle";
    private static final String CLOSED = "historia-zamknieta";
    private static final int MENU_TIMEOUT_MS = 5000;
    private static final int AFTER_CLICK_SLEEP_MS = 1500;
    private static final String OPEN = ReportSaveMacro.OPEN_LINE + "\r\n";
    private static final String LEAVE = click(ARTICLE_TAB) + click(ARTICLE_TAB) + click(ARTICLE_CARD)
            + click(ARTICLE_CARD) + "LABEL|" + CLOSED + "\r\n";

    private PortableHistory() {
    }

    /** Makro, które zaraz po otwarciu Mercalys wchodzi dwa razy w Artykuł; bez otwarcia Mercalys bez zmian. */
    public static String leaveFirst(String macro) {
        int open = macro.indexOf(OPEN);
        if (open < 0) {
            return macro;
        }
        int after = open + OPEN.length();
        return macro.substring(0, after) + LEAVE + macro.substring(after);
    }

    /** Bez elementu makro idzie dalej od swojego menu, a nie staje na samym wychodzeniu. */
    private static String click(String element) {
        return "WEBIFSEEN|Mercalys|" + element + "|" + CLOSED + "|" + MENU_TIMEOUT_MS + "\r\nWEBCLICK|Mercalys|"
                + element + "\r\nSLEEP|" + AFTER_CLICK_SLEEP_MS + "\r\n";
    }
}
