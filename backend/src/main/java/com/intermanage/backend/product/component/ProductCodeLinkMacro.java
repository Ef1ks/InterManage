package com.intermanage.backend.product.component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.intermanage.backend.agent.component.PendingLabelsMacro;
import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Dopięcie kodów EAN z opakowania do artykułów w Mercalys, składane przez serwer (makro {@code CODE_LINK}).
 *
 * <p>Każdy artykuł: Karta Artykułu po EAN-ie z kartoteki z Enterem (karta musi mieć ITM8 artykułu; kod priorytetowy
 * makro odczytuje z karty, bo kod z kartoteki bywa dodatkowym kodem). Pusta karta z pytaniem „w historii Mercalysa
 * odnalezione zostały informacje… Czy chcesz je odtworzyć?” (albo pusta bez pytania) znaczy, że artykułu nie ma
 * w Mercalys: makro odpowiada Nie, a kody wracają jako {@link Outcome#NO_ARTICLE} (artykuł zakłada potem CADBEZP).
 * Karta bez kodu CN („Kody CN, GTU i Split Payment są wymagane”) dostaje kod {@value #CN} jak w makrze ITM8
 * z cadencier. Potem „Kod EAN13” (ar-e005): dwuklik w wiersz kodu priorytetowego i odczyt jego jednostki sprzedaży
 * i kaucji, a dla każdego kodu artykułu po kolei: kod w „Kod EAN13” z Tab, ta sama jednostka, ta sama kaucja (towar
 * bez kaucji: pusta), opakowanie i współczynnik ceny, gdy są podane (kod promocyjny 30… = 0,7), Zatwierdź i Tak przy
 * „Utworzyć zapis?”. Kod, który już jest na liście kodów, nie jest wpisywany drugi raz. Inne pytanie niż „Utworzyć
 * zapis?” (np. „Czy zachować wpis?”, czyli zmiana istniejącego kodu) kończy artykuł bez zapisu.
 *
 * <p>Kod przenoszony z innego artykułu ({@link Release}) makro najpierw tam usuwa: karta po tym kodzie, „Kod EAN13”,
 * a gdy to kod priorytetowy, priorytet dostaje inny kod artykułu albo, gdy innego nie ma, nowy losowy EAN z jednostką przenoszonego.
 * Potem wiersz kodu, Usuń, „Czy usunąć wpis?” = Tak, Powrót i ZER. Pusta karta = kod jest już wolny.
 *
 * <p>Samo usunięcie kodu ({@link Removal}) to te same kroki bez dopinania: priorytet przechodzi na inny kod artykułu,
 * a kod, który jest w Mercalys jedyny, zostaje z powodem (nowego losowego kodu makro wtedy nie tworzy).
 *
 * <p>Na końcu oczekujące etykiety i wysłanie cen na kasy (jak {@link PendingLabelsMacro}), żeby kasa czytała nowy kod
 * od razu. Wynik każdego kodu to linia w podsumowaniu ({@link #outcomes}).
 */
public final class ProductCodeLinkMacro {

    public static final String TITLE = "Dopięcie kodów";
    private static final String WINDOW = "Mercalys";
    private static final String DIALOG = "Les Mousquetaires";
    /** Tylko okna komunikatów (DialogAlert z „Fermer”). */
    private static final String ALERT = "okno dialogowe strony";
    static final String CN = "99999980";
    private static final int PAGE_TIMEOUT_MS = 30_000;
    private static final int LOAD_TIMEOUT_MS = 15_000;
    private static final int ROW_TIMEOUT_MS = 3_000;
    private static final int AFTER_CONFIRM_MS = 1_500;
    private static final int HISTORY_DIALOG_MS = 1_500;
    private static final int CODE_DIALOG_MS = 2_000;
    private static final int CN_ALERT_MS = 500;
    private static final int CN_STEP_MS = 500;
    private static final int EMPTY_CARD_MS = 2_000;
    private static final int BACK_TIMEOUT_MS = 10_000;

    // Karta Artykułu (ar-e001).
    private static final String ARTICLE_TAB = "mnTp_ARTICLE";
    private static final String ARTICLE_MENU = "mnTv_ARTICLE_ar-e001_FicheArticle";
    private static final String CARD_EAN = "txtZ4_CodeEAN_TxtBox";
    private static final String CARD_ITM8 = "txtZ1_CodeITM_TxtBox";
    private static final String CARD_NAME = "txtZ6_Libelle_TxtBox";
    private static final String CARD_APPROVE = "btnB6_Valider_LnkBouton";
    private static final String EAN_CODES = "lnkZ4_CodeEAN_LnkAviso";
    private static final String RESET = "btnB2_RAZ_LnkBouton";
    private static final String BACK = "btnB1_Retour_LnkBouton";
    /** „…w historii Mercalysa odnalezione zostały informacje powiązane z Twoim wpisem. Czy chcesz je odtworzyć?” */
    private static final String HISTORY_QUESTION = "historii";
    // Ekran „Kod CN:” (ar-e131).
    private static final String CN_BUTTON = "Lnk_CodeCN_LnkAviso";
    private static final String CN_SCREEN = "ar-e131";
    private static final String CN_FIELD = "txt_CodeCn_TxtBox";
    private static final String CN_BACK = "btn_Retour_LnkBouton";
    private static final String CARD_SAVE_QUESTIONS = "zachowa;stratami";
    // Karta EAN (ar-e005).
    private static final String GRID = "dgDetail";
    private static final String EAN_DETAIL = "txtZ02_CodeEAN_TxtBox";
    private static final String EAN_UNIT = "lstZ05_Unite_TxtBox";
    private static final String EAN_DEPOSIT = "lstZ06_Consigne_TxtBox";
    /** „Opak. sprzedaż” i „Współcz. ceny” (pola z przecinkiem, np. 1,000). */
    private static final String EAN_PACK = "txnZ08_Conditionnement_TxtBox";
    private static final String EAN_FACTOR = "txnZ09_Coefficient_TxtBox";
    private static final String EAN_APPROVE = "btnB4_Valider_LnkBouton";
    /** Pole „Priorytetowy” i „Usuń” na Karcie EAN (skan 19.12.2026); bez nich makro pomija kod z powodem. */
    private static final String EAN_PRIORITY = "chkZ04_Prioritaire_CheckBox1";
    private static final String EAN_DELETE = "btnB2_Supprimer_LnkBouton";
    private static final String DELETE_QUESTION = "usun";
    private static final String CHECK_DIGIT_QUESTION = "kontroln";
    private static final String CREATE_QUESTION = "Utworzy";
    private static final String KEEP_QUESTION = "zachowa";

    // Odczytane z kodu priorytetowego (WEBREAD), wstawiane w kolejne linie jako %NAZWA%.
    private static final String UNIT_VAR = "JEDN";
    private static final String PRIORITY_VAR = "PRIO";
    private static final String DEPOSIT_VAR = "KAUCJA";

    private static final String LINKED = "Dopięto ";
    private static final String SKIPPED = "Pominięto ";
    private static final String NO_ARTICLE = "Brak artykułu ";
    private static final String REMOVED = "Usunięto ";
    private static final Pattern OUTCOME_LINE = Pattern.compile(
            "^(" + LINKED.strip() + "|" + SKIPPED.strip() + "|" + NO_ARTICLE.strip() + "|" + REMOVED.strip()
                    + ") (\\d+)(?:: (.+))?$",
            Pattern.MULTILINE);
    private static final String NEW_PRIORITY = "Nowy priorytet zamiast ";
    private static final Pattern PRIORITY_LINE = Pattern.compile("^" + NEW_PRIORITY + "(\\d+): (\\d+)$",
            Pattern.MULTILINE);

    /**
     * Kod do dopięcia; {@code noDeposit}: towar bez kaucji, kod dostaje pustą kaucję. {@code pack}: „Opak. sprzedaż”
     * kodu, {@code factor}: „Współcz. ceny” kodu promocyjnego; puste = wartość, którą wstawia Mercalys.
     */
    public record Code(String ean, boolean noDeposit, BigDecimal pack, BigDecimal factor) {

        public Code(String ean, boolean noDeposit) {
            this(ean, noDeposit, null, null);
        }
    }

    /**
     * Artykuł z EAN-em priorytetowym, po którym otwiera się jego karta, i kody do dopięcia. {@code newArticle}:
     * świeżo założony, ITM8 nieznany ({@code itm8} to jego EAN), więc kartę sprawdza się po EAN-ie. {@code release}:
     * artykuł, z którego kod (wtedy jeden) się przenosi; puste = kod jest wolny.
     */
    public record Item(String itm8, String priorityEan, String name, List<Code> codes, boolean newArticle,
            Release release) {

        public Item(String itm8, String priorityEan, String name, List<Code> codes) {
            this(itm8, priorityEan, name, codes, false, null);
        }
    }

    /**
     * Artykuł, z którego makro najpierw usuwa kod: {@code otherCodes} to jego inne kody (kandydaci na priorytetowy),
     * {@code spareEan} nowy kod, gdy żadnego z nich w Mercalys nie ma ({@code null} = wtedy kod zostaje).
     * {@code itm8} świeżo założonego artykułu to jego EAN ({@code newArticle}), więc kartę sprawdza się po EAN-ie.
     */
    public record Release(String itm8, String name, List<String> otherCodes, String spareEan, boolean newArticle) {

        public Release(String itm8, String name, List<String> otherCodes, String spareEan) {
            this(itm8, name, otherCodes, spareEan, false);
        }
    }

    /** Samo usunięcie kodu z artykułu. */
    public record Removal(String ean, Release release) {
    }

    public enum Outcome {
        LINKED, SKIPPED, NO_ARTICLE, REMOVED
    }

    /** Wynik kodu z podsumowania makra; {@code reason} tylko przy pominiętym. */
    public record Result(Outcome outcome, String reason) {
    }

    private ProductCodeLinkMacro() {
    }

    public static String build(List<Item> items) {
        return build(items, true);
    }

    /** {@code sendPrices}: etykiety i kasy na końcu; bez nich, gdy zaraz po tym makrze idzie makro PLU, które je robi. */
    public static String build(List<Item> items, boolean sendPrices) {
        return build(items, List.of(), sendPrices);
    }

    /** Najpierw kody do usunięcia ({@code removals}), potem do dopięcia. */
    public static String build(List<Item> items, List<Removal> removals, boolean sendPrices) {
        List<String> out = new ArrayList<>();
        if (!removals.isEmpty()) {
            out.add("# Usunięcie kodów: " + removals.size());
        }
        if (!items.isEmpty()) {
            out.add("# " + TITLE + ": " + items.stream().mapToInt(item -> item.codes().size()).sum());
        }
        out.add(ReportSaveMacro.OPEN_LINE);
        out.addAll(openCard());
        for (Removal removal : removals) {
            out.addAll(steps(removal));
        }
        for (int index = 0; index < items.size(); index++) {
            out.addAll(steps(items.get(index), index + 1, items.size()));
        }
        out.add(MacroSteps.END);
        // Mercalys sam dodaje artykuł z nowym kodem do oczekujących etykiet; kasy dostają kod od razu.
        if (sendPrices) {
            out.add(PendingLabelsMacro.LABELS_LINE);
            out.add(PendingLabelsMacro.TILLS_LINE);
        }
        out.add("WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
    }

    private static List<String> openCard() {
        return List.of(
                web("WEBENSURE", ARTICLE_MENU, ARTICLE_TAB),
                web("WEBCLICK", ARTICLE_MENU),
                "SLEEP|" + AFTER_CONFIRM_MS,
                web("WEBWAIT", CARD_EAN, "", PAGE_TIMEOUT_MS));
    }

    private static List<String> steps(Item item, int number, int count) {
        String card = key(item.itm8());
        String priority = key(item.priorityEan());
        List<String> codes = item.codes().stream().map(code -> key(code.ean())).toList();
        String cnCheck = "cn-" + card;
        String cnReady = "cn-jest-" + card;
        String cnFix = "cn-popraw-" + card;
        String noCn = "brak-cn-" + card;
        String otherAlert = "komunikat-" + card;
        String noArticle = "brak-artykulu-" + card;
        String emptyCard = "pusta-karta-" + card;
        String otherEan = "inny-ean-" + card;
        String noRow = "brak-wiersza-" + card;
        String leave = "wyjscie-" + card;
        String menu = "menu-" + card;
        String clear = "czysc-" + card;
        List<String> out = new ArrayList<>();
        out.add(MacroSteps.step("artykuł " + card + ", kody " + String.join(", ", codes)));
        out.add("# " + number + "/" + count + ": " + item.name() + " (" + (item.newArticle() ? "nowy" : "ITM8 " + card)
                + ", EAN " + priority + "), kody " + String.join(", ", codes));
        String end = "koniec-" + card;
        if (item.release() != null) {
            out.addAll(release(item.release(), codes.getFirst(), card, end));
        }
        out.add(web("WEBWAIT", CARD_EAN, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBKEY", CARD_EAN, "^a" + priority + "{Enter}"));
        // Pytanie o historię albo komunikat o kodach CN wstrzymują wczytanie karty: brak nazwy rozstrzyga się po nich.
        out.add(web("WEBIFVALUE", CARD_NAME, "\\S", cnCheck, LOAD_TIMEOUT_MS));
        out.add("LABEL|" + cnCheck);
        out.add("IFDIALOG|" + DIALOG + "|" + HISTORY_QUESTION + "|Non|" + cnFix + "|" + HISTORY_DIALOG_MS);
        out.add(jump(noArticle, ""));
        out.add("LABEL|" + cnFix);
        out.add("WEBIFSEEN|" + ALERT + "|Fermer|" + cnReady + "|" + CN_ALERT_MS);
        out.add("IFDIALOG|" + ALERT + "|Kody CN|Fermer|" + otherAlert + "|" + CN_STEP_MS);
        out.add(web("WEBIFVALUE", CARD_NAME, "\\S", emptyCard, LOAD_TIMEOUT_MS));
        out.addAll(enterCn(noCn));
        out.addAll(saveCard(noCn));
        out.add(jump(cnReady, ""));
        out.add("LABEL|" + otherAlert);
        // Inny komunikat (np. stawka VAT niedozwolona przez kod CN): artykuł do poprawy ręcznej.
        out.add("WEBDIALOG|" + ALERT + "|*|Fermer|" + CN_STEP_MS);
        out.addAll(notes(otherAlert, SKIPPED, codes,
                "komunikat Mercalys przy otwarciu karty (kod CN albo VAT), popraw kartę ręcznie"));
        out.add(jump(leave, ""));

        out.add("LABEL|" + cnReady);
        out.add(web("WEBIFVALUE", CARD_NAME, "\\S", emptyCard, ROW_TIMEOUT_MS));
        // Kod z kartoteki bywa dodatkowym kodem artykułu: karta sprawdza się po ITM8, a kod priorytetowy to ten, który
        // karta pokazuje w „Kod EAN13” (test 17.12.2026: karta po 5901483087814 pokazała 5901483001032).
        out.add(item.newArticle() ? web("WEBIFVALUE", CARD_EAN, "^0*" + priority + "$", otherEan, ROW_TIMEOUT_MS)
                : web("WEBIFVALUE", CARD_ITM8, "^0*" + card + "$", otherEan, ROW_TIMEOUT_MS));
        out.add(web("WEBREAD", CARD_EAN, PRIORITY_VAR, "^\\s*\\d{8,13}\\s*$", ROW_TIMEOUT_MS));
        out.add(web("WEBWAIT", EAN_CODES, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBCLICK", EAN_CODES));
        out.add(web("WEBWAIT", EAN_DETAIL, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBIFDBLROW", GRID, "%" + PRIORITY_VAR + "%", noRow, LOAD_TIMEOUT_MS));
        out.add(web("WEBVALUE", EAN_DETAIL, "^0*%" + PRIORITY_VAR + "%$", PAGE_TIMEOUT_MS));
        out.add(web("WEBREAD", EAN_UNIT, UNIT_VAR, "^\\s*\\d+\\s*$", PAGE_TIMEOUT_MS));
        out.add(web("WEBREAD", EAN_DEPOSIT, DEPOSIT_VAR, "^\\s*\\d*\\s*$", PAGE_TIMEOUT_MS));
        for (int index = 0; index < item.codes().size(); index++) {
            out.addAll(code(item.codes().get(index), card, index, codes, leave));
        }
        out.add(web("WEBCLICK", BACK));
        out.add(dialog("WEBDIALOG", KEEP_QUESTION, "Non", AFTER_CONFIRM_MS));
        out.add(web("WEBWAIT", RESET, "", PAGE_TIMEOUT_MS));
        out.add(jump(clear, ""));

        out.add("LABEL|" + noArticle);
        out.add("LABEL|" + emptyCard);
        out.addAll(notes(noArticle, NO_ARTICLE, codes, null));
        out.add(jump(clear, ""));
        out.add("LABEL|" + otherEan);
        out.addAll(notes(otherEan, SKIPPED, codes, "po kodzie " + priority + " otwiera się karta "
                + (item.newArticle() ? "z innym EAN-em" : "z innym ITM8 niż " + card)));
        out.add(jump(clear, ""));
        out.add("LABEL|" + noCn);
        out.add("WEBDIALOG|" + ALERT + "|CN;GTU;Split;stawk|Fermer|" + AFTER_CONFIRM_MS);
        out.addAll(notes(noCn, SKIPPED, codes, "nie udało się wpisać kodu CN na karcie"));
        out.add(jump(leave, ""));
        out.add("LABEL|" + noRow);
        out.addAll(notes(noRow, SKIPPED, codes, "na liście kodów EAN nie ma kodu priorytetowego z karty"));
        out.add(jump(leave, ""));

        // Wyjście bez zapisu z Karty EAN albo z karty: Mercalys może zapytać o zachowanie wpisu.
        out.add("LABEL|" + leave);
        out.add(web("WEBCLICK", BACK));
        out.add(dialog("WEBDIALOG", KEEP_QUESTION + ";zapis", "Non", AFTER_CONFIRM_MS));
        out.add(web("WEBIFSEEN", RESET, menu, BACK_TIMEOUT_MS));
        out.add(jump(clear, ""));
        out.add("LABEL|" + menu);
        out.addAll(openCard());

        out.add("LABEL|" + clear);
        out.addAll(clearCard("pusta-" + card));
        out.add("LABEL|" + end);
        return out;
    }

    private static List<String> steps(Removal removal) {
        String ean = key(removal.ean());
        String card = key(removal.release().itm8());
        String end = "koniec-usun-" + ean;
        List<String> out = new ArrayList<>();
        out.add(MacroSteps.step("usunięcie kodu " + ean));
        out.addAll(release(removal.release(), ean, card, end));
        // Kodu nie ma już przy artykule: usunięty teraz albo wcześniej ręcznie.
        out.add(jump(end, REMOVED + ean));
        out.add("LABEL|" + end);
        return out;
    }

    /** ZER. po artykule (na pustej karcie jest wyłączony). */
    private static List<String> clearCard(String empty) {
        return List.of(
                web("WEBIFVALUE", CARD_NAME, "\\S", empty, EMPTY_CARD_MS),
                web("WEBCLICK", RESET),
                web("WEBVALUE", CARD_NAME, "^$", PAGE_TIMEOUT_MS),
                "LABEL|" + empty);
    }

    /**
     * Usunięcie kodu ze starego artykułu. Karta otwiera się po samym kodzie, więc Mercalys mówi, czyj jest teraz.
     * Kod wolny albo już przy artykule docelowym ({@code target}) przechodzi do dopięcia, a każda przeszkoda to wpis
     * z powodem i przeskok do {@code end}.
     */
    private static List<String> release(Release release, String ean, String target, String end) {
        String from = key(release.itm8());
        String id = from + "-" + ean;
        String history = "stary-historia-" + id;
        String alert = "stary-cn-" + id;
        String otherAlert = "stary-komunikat-" + id;
        String noCn = "stary-brak-cn-" + id;
        String ready = "stary-karta-" + id;
        String foreign = "stary-inny-" + id;
        String stranger = "stary-obcy-" + id;
        String delete = "stary-usun-" + id;
        String noPriority = "stary-brak-priorytetu-" + id;
        String notSaved = "stary-bez-zapisu-" + id;
        String noDelete = "stary-brak-usun-" + id;
        String deleted = "stary-usuniety-" + id;
        String gone = "stary-nie-ma-" + id;
        String free = "stary-wolny-" + id;
        String leave = "stary-wyjscie-" + id;
        String menu = "stary-menu-" + id;
        String failed = "stary-koniec-" + id;
        List<String> codes = List.of(ean);
        List<String> out = new ArrayList<>();
        String cardOf = release.newArticle() ? CARD_EAN : CARD_ITM8;
        out.add("# Kod " + ean + (release.spareEan() == null ? " do usunięcia z: " : " przeniesiony z: ")
                + release.name() + (release.newArticle() ? " (nowy, EAN " : " (ITM8 ") + from + ")");
        out.add(web("WEBWAIT", CARD_EAN, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBKEY", CARD_EAN, "^a" + ean + "{Enter}"));
        out.add(web("WEBIFVALUE", CARD_NAME, "\\S", history, LOAD_TIMEOUT_MS));
        out.add("LABEL|" + history);
        // Kod tylko w historii albo pusta karta: usunięty wcześniej ręcznie.
        out.add("IFDIALOG|" + DIALOG + "|" + HISTORY_QUESTION + "|Non|" + alert + "|" + HISTORY_DIALOG_MS);
        out.add(jump(free, ""));
        out.add("LABEL|" + alert);
        out.add("WEBIFSEEN|" + ALERT + "|Fermer|" + ready + "|" + CN_ALERT_MS);
        out.add("IFDIALOG|" + ALERT + "|Kody CN|Fermer|" + otherAlert + "|" + CN_STEP_MS);
        out.add(web("WEBIFVALUE", CARD_NAME, "\\S", free, LOAD_TIMEOUT_MS));
        out.addAll(enterCn(noCn));
        out.addAll(saveCard(noCn));
        out.add("LABEL|" + ready);
        out.add(web("WEBIFVALUE", CARD_NAME, "\\S", free, ROW_TIMEOUT_MS));
        out.add(web("WEBIFVALUE", cardOf, "^0*" + from + "$", foreign, ROW_TIMEOUT_MS));
        out.add(web("WEBCLICK", EAN_CODES));
        out.add(web("WEBWAIT", EAN_DETAIL, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBIFDBLROW", GRID, ean, gone, LOAD_TIMEOUT_MS));
        out.add(web("WEBVALUE", EAN_DETAIL, "^0*" + ean + "$", PAGE_TIMEOUT_MS));
        out.add(web("WEBIFSEEN", EAN_DELETE, noDelete, ROW_TIMEOUT_MS));
        out.add(web("WEBIFSEEN", EAN_PRIORITY, noPriority, ROW_TIMEOUT_MS));
        out.add(web("WEBIFVALUE", EAN_PRIORITY, "^tak$", delete, 1000));

        // Nowy kod dostaje jednostkę sprzedaży przenoszonego (sztuki; numeru sztuk w Mercalys nie znamy).
        out.add(web("WEBREAD", EAN_UNIT, UNIT_VAR, "^\\s*\\d+\\s*$", PAGE_TIMEOUT_MS));
        // Kod priorytetowy: priorytet na pierwszy inny kod z listy, a bez innego na nowy losowy.
        for (String other : release.otherCodes()) {
            String next = "stary-nie-" + id + "-" + other;
            out.add(web("WEBIFDBLROW", GRID, other, next, 500));
            out.add(web("WEBVALUE", EAN_DETAIL, "^0*" + other + "$", PAGE_TIMEOUT_MS));
            out.addAll(makePriority(notSaved));
            out.add(jump(delete, NEW_PRIORITY + ean + ": " + other));
            out.add("LABEL|" + next);
        }
        if (release.spareEan() == null) {
            String only = "stary-jedyny-" + id;
            out.addAll(notes(only, SKIPPED, codes, "to jedyny kod artykułu " + release.name()
                    + " w Mercalys, a artykuł nie może zostać bez kodu"));
            out.add(jump(leave, ""));
        } else {
            String noHistory = "stary-nowy-" + id;
            out.add(web("WEBKEY", EAN_DETAIL, "^a" + release.spareEan() + "{Tab}"));
            out.add(dialog("WEBDIALOG", CHECK_DIGIT_QUESTION, "Oui", AFTER_CONFIRM_MS));
            out.add("IFDIALOG|" + DIALOG + "|" + HISTORY_QUESTION + "|Non|" + noHistory + "|500");
            out.add("LABEL|" + noHistory);
            out.add(web("WEBKEY", EAN_UNIT, "^a%" + UNIT_VAR + "%{Tab}"));
            out.add(web("WEBVALUE", EAN_UNIT, "^\\s*0*%" + UNIT_VAR + "%\\s*$", LOAD_TIMEOUT_MS));
            out.addAll(makePriority(notSaved));
            // Kartoteka od razu zna nowy kod: następne makra nie szukają artykułu po przeniesionym.
            out.add(jump(delete, NEW_PRIORITY + ean + ": " + key(release.spareEan())));
        }

        out.add("LABEL|" + delete);
        out.add(web("WEBWAIT", EAN_DETAIL, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBDBLROW", GRID, ean, LOAD_TIMEOUT_MS));
        out.add(web("WEBVALUE", EAN_DETAIL, "^0*" + ean + "$", PAGE_TIMEOUT_MS));
        // Usunięcie priorytetowego kodu zostawiłoby artykuł bez priorytetu.
        out.add(web("WEBIFVALUE", EAN_PRIORITY, "^nie$", notSaved, LOAD_TIMEOUT_MS));
        out.add(web("WEBCLICK", EAN_DELETE));
        out.add("IFDIALOG|" + DIALOG + "|" + DELETE_QUESTION + "|Oui|" + noDelete + "|" + LOAD_TIMEOUT_MS);
        out.add("SLEEP|" + AFTER_CONFIRM_MS);
        out.add("WEBIFSEEN|" + ALERT + "|Fermer|" + deleted + "|" + CN_ALERT_MS);
        out.add("LABEL|" + noDelete);
        out.add("WEBDIALOG|" + ALERT + "|*|Fermer|" + CN_STEP_MS);
        out.addAll(notes(noDelete, SKIPPED, codes, "nie udało się usunąć kodu z artykułu " + release.name()
                + " (ITM8 " + from + "), usuń go ręcznie i ponów"));
        out.add(jump(leave, ""));

        out.add("LABEL|" + deleted);
        out.add("LABEL|" + gone);
        out.add(web("WEBCLICK", BACK));
        out.add(dialog("WEBDIALOG", KEEP_QUESTION, "Non", AFTER_CONFIRM_MS));
        out.add(web("WEBWAIT", RESET, "", PAGE_TIMEOUT_MS));
        out.addAll(clearCard("stary-pusta-" + id));
        out.add(jump(free, ""));

        // Karta innego artykułu niż w danych: docelowy ma już ten kod, cudzego nie ruszamy.
        out.add("LABEL|" + foreign);
        out.add(web("WEBIFVALUE", CARD_ITM8, "^0*" + target + "$", stranger, 500));
        out.addAll(clearCard("stary-pusta-cel-" + id));
        out.add(jump(free, ""));
        out.add("LABEL|" + stranger);
        out.addAll(notes(stranger, SKIPPED, codes, "kod ma w Mercalys jeszcze inny artykuł niż " + release.name()));
        out.addAll(clearCard("stary-pusta-obcy-" + id));
        out.add(jump(end, ""));

        out.add("LABEL|" + otherAlert);
        out.add("WEBDIALOG|" + ALERT + "|*|Fermer|" + CN_STEP_MS);
        out.addAll(notes(otherAlert, SKIPPED, codes, "komunikat Mercalys przy otwarciu karty " + release.name()
                + " (kod CN albo VAT), popraw kartę ręcznie"));
        out.add(jump(leave, ""));
        out.add("LABEL|" + noCn);
        out.add("WEBDIALOG|" + ALERT + "|CN;GTU;Split;stawk|Fermer|" + AFTER_CONFIRM_MS);
        out.addAll(notes(noCn, SKIPPED, codes, "nie udało się wpisać kodu CN na karcie " + release.name()));
        out.add(jump(leave, ""));
        out.add("LABEL|" + noPriority);
        out.addAll(notes(noPriority, SKIPPED, codes, "makro nie znalazło pola „Priorytetowy” na liście kodów EAN"));
        out.add(jump(leave, ""));
        out.add("LABEL|" + notSaved);
        out.add("WEBDIALOG|" + ALERT + "|*|Fermer|" + CN_STEP_MS);
        out.addAll(notes(notSaved, SKIPPED, codes, "nie udało się ustawić innego kodu priorytetowego na artykule "
                + release.name() + " (ITM8 " + from + ")"));

        out.add("LABEL|" + leave);
        out.add(web("WEBCLICK", BACK));
        out.add(dialog("WEBDIALOG", KEEP_QUESTION + ";zapis", "Non", AFTER_CONFIRM_MS));
        out.add(web("WEBIFSEEN", RESET, menu, BACK_TIMEOUT_MS));
        out.add(jump(failed, ""));
        out.add("LABEL|" + menu);
        out.addAll(openCard());
        out.add("LABEL|" + failed);
        out.addAll(clearCard("stary-pusta-koniec-" + id));
        out.add(jump(end, ""));
        out.add("LABEL|" + free);
        return out;
    }

    /** Priorytet na kodzie otwartym na Karcie EAN i zapis; istniejący kod pyta o zachowanie, nowy o utworzenie. */
    private static List<String> makePriority(String notSaved) {
        return List.of(
                web("WEBCHECK", EAN_PRIORITY),
                "SLEEP|" + CN_STEP_MS,
                web("WEBIFVALUE", EAN_PRIORITY, "^tak$", notSaved, ROW_TIMEOUT_MS),
                web("WEBCLICK", EAN_APPROVE),
                "IFDIALOG|" + DIALOG + "|" + KEEP_QUESTION + ";" + CREATE_QUESTION + "|Oui|" + notSaved + "|"
                        + LOAD_TIMEOUT_MS,
                "SLEEP|" + AFTER_CONFIRM_MS);
    }

    /** Jeden kod na Karcie EAN: jednostka i kaucja jak na kodzie priorytetowym, Zatwierdź, Tak przy utworzeniu. */
    private static List<String> code(Code code, String card, int index, List<String> codes, String leave) {
        String ean = key(code.ean());
        String absent = "nowy-" + card + "-" + ean;
        String noHistory = "bez-historii-" + card + "-" + ean;
        String noAlert = "bez-komunikatu-" + card + "-" + ean;
        String created = "utworz-" + card + "-" + ean;
        String next = "dalej-" + card + "-" + ean;
        List<String> rest = codes.subList(index, codes.size());
        List<String> out = new ArrayList<>();
        out.add("# Kod " + ean + (code.noDeposit() ? " (bez kaucji)" : "")
                + (code.pack() == null ? "" : ", opakowanie " + decimal(code.pack()))
                + (code.factor() == null ? "" : ", współczynnik ceny " + decimal(code.factor())));
        // Kod już jest przy artykule (np. dopięty ręcznie): nic do zapisania.
        out.add(web("WEBIFDBLROW", GRID, ean, absent, 500));
        out.add(jump(next, LINKED + ean));
        out.add("LABEL|" + absent);
        out.add(web("WEBKEY", EAN_DETAIL, "^a" + ean + "{Tab}"));
        out.add("IFDIALOG|" + DIALOG + "|" + HISTORY_QUESTION + "|Non|" + noHistory + "|" + CODE_DIALOG_MS);
        out.add("LABEL|" + noHistory);
        // Komunikat po kodzie (np. kod przy innym artykule): kod i dalsze kody artykułu pominięte.
        out.add("WEBIFSEEN|" + ALERT + "|Fermer|" + noAlert + "|" + CN_ALERT_MS);
        out.add("WEBDIALOG|" + ALERT + "|*|Fermer|" + CN_STEP_MS);
        out.addAll(notes(noAlert, SKIPPED, rest, "Mercalys nie przyjął kodu " + ean + " (komunikat po wpisaniu)"));
        out.add(jump(leave, ""));
        out.add("LABEL|" + noAlert);
        out.add(web("WEBVALUE", EAN_DETAIL, "^0*" + ean + "$", LOAD_TIMEOUT_MS));
        out.add(web("WEBKEY", EAN_UNIT, "^a%" + UNIT_VAR + "%{Tab}"));
        out.add(web("WEBVALUE", EAN_UNIT, "^\\s*0*%" + UNIT_VAR + "%\\s*$", LOAD_TIMEOUT_MS));
        if (code.noDeposit()) {
            out.add(web("WEBVALUE", EAN_DEPOSIT, "^\\s*0*\\s*$", LOAD_TIMEOUT_MS));
        } else {
            out.add(web("WEBKEY", EAN_DEPOSIT, "^a%" + DEPOSIT_VAR + "%{Tab}"));
            out.add(web("WEBVALUE", EAN_DEPOSIT, "^\\s*0*%" + DEPOSIT_VAR + "%\\s*$", LOAD_TIMEOUT_MS));
        }
        if (code.pack() != null) {
            out.add(web("WEBKEY", EAN_PACK, "^a" + decimal(code.pack()) + "{Tab}"));
            out.add(web("WEBVALUE", EAN_PACK, decimalPattern(code.pack()), LOAD_TIMEOUT_MS));
        }
        if (code.factor() != null) {
            out.add(web("WEBKEY", EAN_FACTOR, "^a" + decimal(code.factor()) + "{Tab}"));
            out.add(web("WEBVALUE", EAN_FACTOR, decimalPattern(code.factor()), LOAD_TIMEOUT_MS));
        }
        out.add(web("WEBVALUE", EAN_DETAIL, "^0*" + ean + "$"));
        out.add(web("WEBCLICK", EAN_APPROVE));
        // Tylko utworzenie nowego kodu: „Czy zachować wpis?” zmieniłby istniejący kod.
        out.add("IFDIALOG|" + DIALOG + "|" + CREATE_QUESTION + "|Oui|" + created + "|" + PAGE_TIMEOUT_MS);
        out.add("SLEEP|" + AFTER_CONFIRM_MS);
        out.add(jump(next, LINKED + ean));
        out.add("LABEL|" + created);
        out.add(dialog("WEBDIALOG", KEEP_QUESTION, "Non", AFTER_CONFIRM_MS));
        out.addAll(notes(created, SKIPPED, rest, "Mercalys zamiast utworzyć kod " + ean + " chciał zmienić istniejący"));
        out.add(jump(leave, ""));
        out.add("LABEL|" + next);
        return out;
    }

    /** „Kod CN:” z karty (ar-e131): kod w polu, Enter, Tak, Powrót na kartę, którą zapisuje {@link #saveCard}. */
    private static List<String> enterCn(String noCn) {
        return List.of(
                web("WEBCLICK", CN_BUTTON),
                web("WEBPAGE", CN_SCREEN, CN_FIELD, PAGE_TIMEOUT_MS),
                web("WEBKEY", CN_FIELD, "^a" + CN),
                web("WEBIFVALUE", CN_FIELD, "^\\s*" + CN + "\\s*$", noCn, 5000),
                web("WEBKEY", CN_FIELD, "{Enter}"),
                "SLEEP|" + CN_STEP_MS,
                "WEBDIALOG|" + ALERT + "|stawk;kodu CN|Fermer|" + CN_STEP_MS,
                "KEY|{Enter}",
                dialog("WEBDIALOG", "zachowa;Utworzy", "Oui", 10_000),
                "SLEEP|" + CN_STEP_MS,
                web("WEBCLICK", CN_BACK),
                dialog("WEBDIALOG", "zachowa;zapis", "Oui", AFTER_CONFIRM_MS),
                web("WEBIFSEEN", RESET, noCn, PAGE_TIMEOUT_MS));
    }

    private static List<String> saveCard(String noCn) {
        return List.of(
                web("WEBCLICK", CARD_APPROVE),
                "IFDIALOG|" + DIALOG + "|" + CARD_SAVE_QUESTIONS + "|Oui|" + noCn + "|" + PAGE_TIMEOUT_MS,
                dialog("WEBDIALOG", CARD_SAVE_QUESTIONS, "Oui", AFTER_CONFIRM_MS),
                "SLEEP|" + AFTER_CONFIRM_MS,
                web("WEBIFVALUE", CARD_NAME, "\\S", noCn, LOAD_TIMEOUT_MS),
                web("WEBVALUE", CARD_ITM8, "^0*[1-9]\\d*$", PAGE_TIMEOUT_MS));
    }

    /**
     * Wpis do podsumowania dla każdego kodu: „Dopięto 590…”, „Pominięto 590…: powód”, „Brak artykułu 590…”. Każdy wpis
     * to przeskok do linii zaraz za nim ({@code place}: etykieta miejsca, żeby nazwy się nie powtarzały).
     */
    private static List<String> notes(String place, String prefix, List<String> codes, String reason) {
        List<String> out = new ArrayList<>();
        for (String code : codes) {
            String after = "wpis-" + place + "-" + code;
            out.add(jump(after, prefix + code + (reason == null ? "" : ": " + reason)));
            out.add("LABEL|" + after);
        }
        return out;
    }

    /** Liczba jak w polu Mercalys: przecinek dziesiętny, bez zbędnych zer (0,7; 0,25; 1). */
    static String decimal(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    /** Wartość pola po wpisaniu: Mercalys dopisuje zera („0,700”), część całkowita 0 bywa pusta. */
    static String decimalPattern(BigDecimal value) {
        String plain = value.stripTrailingZeros().toPlainString();
        int dot = plain.indexOf('.');
        String whole = (dot < 0 ? plain : plain.substring(0, dot)).replaceFirst("^0+", "");
        String fraction = dot < 0 ? "" : plain.substring(dot + 1);
        return "^\\s*0*" + whole + (fraction.isEmpty() ? "([,.]0*)?" : "[,.]" + fraction + "0*") + "\\s*$";
    }

    /** Wyniki kodów z podsumowania makra (klucz: EAN bez zer wiodących); ostatni wpis kodu wygrywa. */
    public static Map<String, Result> outcomes(String message) {
        Map<String, Result> result = new LinkedHashMap<>();
        Matcher matcher = OUTCOME_LINE.matcher(message == null ? "" : message.replace("\r", ""));
        while (matcher.find()) {
            Outcome outcome = switch (matcher.group(1)) {
                case "Dopięto" -> Outcome.LINKED;
                case "Brak artykułu" -> Outcome.NO_ARTICLE;
                case "Usunięto" -> Outcome.REMOVED;
                default -> Outcome.SKIPPED;
            };
            result.put(matcher.group(2), new Result(outcome, matcher.group(3) == null ? null
                    : matcher.group(3).strip()));
        }
        return result;
    }

    /** Kody, którym makro odebrało priorytet: usunięty kod → nowy priorytetowy (bez zer wiodących). */
    public static Map<String, String> newPriorities(String message) {
        Map<String, String> result = new LinkedHashMap<>();
        Matcher matcher = PRIORITY_LINE.matcher(message == null ? "" : message.replace("\r", ""));
        while (matcher.find()) {
            result.put(matcher.group(1), matcher.group(2));
        }
        return result;
    }

    /** Kod bez znaków spoza cyfr i bez zer wiodących. */
    public static String key(String code) {
        return code == null ? "" : code.replaceAll("\\D", "").replaceFirst("^0+", "");
    }

    /**
     * Bezwarunkowy przeskok z opcjonalnym wpisem do podsumowania: okna o takim numerze nigdy nie ma, więc WEBIFSEEN
     * przeskakuje od razu.
     */
    private static String jump(String label, String note) {
        return "WEBIFSEEN|ahk_id 1|brak|" + label + "|0" + (note.isEmpty() ? "" : "|" + note);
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
