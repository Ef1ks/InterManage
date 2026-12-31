package com.intermanage.backend.promotion.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.intermanage.backend.agent.component.PendingLabelsMacro;
import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Wprowadzanie promocji składane przez serwer (agent sklepu wykonuje tylko makra z serwera): te same polecenia co
 * {@code buildPromoEntryMacro} w {@code mercalys-macro.ts}; zmiana ekranów Mercalys = zmiana w obu miejscach.
 *
 * <p>Taryfa → Wprowadzanie promocji (ar-e072), kod i nazwa operacji (istniejąca operacja z tym kodem jest usuwana), typ 1,
 * początek (gdy po dziś), koniec = najpóźniejszy koniec artykułów, Zatwierdź, Tak, Wpisz (ar-e074); dla każdego artykułu
 * EAN, kod stawki VAT, gdy Mercalys go wyzeruje (okno o kodzie CN), początek zakupu, gdy został pusty, koniec sprzedaży, cena z Enterem, Tak przy sprzedaży
 * ze stratą (tylko czasem) i Tak przy „Utworzyć zapis ?”. Na końcu Powrót i Mercalys na pasek zadań. Odtwarzacz od 0.50.
 */
public final class PromoEntryMacro {

    private static final String WINDOW = "Mercalys";
    private static final String PROGRAM_WINDOW = ReportSaveMacro.PROGRAM_WINDOW;
    private static final String DIALOG = "Les Mousquetaires";
    private static final int PAGE_TIMEOUT_MS = 30000;
    private static final int LOSS_DIALOG_TIMEOUT_MS = 3000;

    private static final String TARIFF_TAB = "mnTp_TARIF";
    private static final String MENU_ITEM = "mnTv_TARIF_ar-e072_SaisieDesPromos";
    private static final String CODE_FIELD = "lstZ1_CodeOp_TxtBox";
    private static final String NAME_FIELD = "txtZ2_LibelleOp_TxtBox";
    private static final String TYPE_FIELD = "lstZ3_TypeOp_TxtBox";
    private static final String TYPE = "1";
    private static final String START_FIELD = "txdZ6_DebutOp_TxtBox";
    private static final String END_FIELD = "txdZ7_FinOp_TxtBox";
    private static final String APPROVE_BUTTON = "btnB6_Valider_LnkBouton";
    private static final String ENTER_BUTTON = "btnB2_Saisir_LnkBouton";
    private static final String ARTICLE_FIELD = "txtZ8_CodeArticle_TxtBox";
    /**
     * Początek zakupu artykułu: Mercalys podpowiada go po EAN-ie, ale przy lagach zostawał pusty i zapis artykułu kończył
     * się błędem (18.12.2026). Makro wpisuje wtedy początek operacji.
     */
    private static final String PURCHASE_START_FIELD = "txdZ9_DebutAchat_TxtBox";
    private static final String SALE_END_FIELD = "txdZ12_FinVentePDV_TxtBox";
    private static final String PRICE_FIELD = "txpZ25_PrixPromoPDV_TxtBox";
    private static final String CREATE_TEXT = "Utworzy";
    private static final String DELETE_BUTTON = "btnB3_Supprimer_LnkBouton";
    private static final String DELETE_TEXT = "usun";
    private static final String FREE_CODE_LABEL = "KOD_WOLNY";
    private static final String LOSS_TEXT = "ze strat";
    /**
     * „Nieprawidłowy typ stawki promocyjnej … w tej samej dacie w operacji nr … Kontynuować ?”: inna promocja tego
     * artykułu w tym dniu zostaje zamieniona naszą (to właśnie ustawiamy), więc Tak. Czasem po pytaniu o stratę.
     */
    private static final String QUESTIONS = LOSS_TEXT + ";stawki promocyjnej";
    private static final String BACK_BUTTON = "btnB1_Retour_LnkBouton";
    /**
     * Komunikaty o stawce VAT i kodzie CN po EAN-ie (tylko czasem, sam „Fermer” = Zamknij, okno „:: MERCALYS - Les
     * Mousquetaires ::”): „Wprowadzona stawka podatkowa nie jest dozwolona dla wprowadzonego kodu CN”, „Przed
     * kontynuacją popraw kartę artykułu. Aby zobaczyć dozwoloną stawkę VAT wprowadź kod CN” (skan 26.11.2026), „Kody CN,
     * GTU i Split Payment są wymagane”.
     */
    private static final String CN_TEXT = "kod CN;kodu CN;Kody CN;dozwolon;stawk;GTU";
    private static final String CN_CLOSE_BUTTON = "Fermer";
    private static final String VAT_FIELD = "lstZ22_TVA_TxtBox";

    private static final String DATES_AGAIN_LABEL = "DATY_PONOWNIE";
    private static final String DATES_OK_LABEL = "DATY_OK";
    /** Po typie operacji Mercalys przeładowuje stronę (podpowiada daty), dopiero potem makro wpisuje daty. */
    private static final int AFTER_TYPE = 2500;
    /** Tyle makro czeka, aż wpisane daty będą w polach, zanim wpisze je drugi raz. */
    private static final int DATE_CHECK = 2000;
    /** Między datą początku a końca. */
    private static final int BEFORE_END_DATE = 1000;
    /** Po EAN-ie, gdy pola mają jeszcze dane poprzedniego artykułu, więc nie widać, że nowy się wczytał. */
    private static final int AFTER_EAN = 800;
    /** Po wczytaniu artykułu strona ustawia jeszcze kursor. */
    private static final int AFTER_LOAD = 200;
    /** Tyle makro czeka na artykuł przy wolnym Mercalysie; wczytany ma podpowiedziany początek zakupu. */
    private static final int SLOW_ARTICLE = 15000;
    /** Tyle makro czeka na wpisany koniec sprzedaży, zanim wypełni pola artykułu drugi raz. */
    private static final int SALE_END_CHECK = 2000;
    private static final int AFTER_SAVE = 1500;
    private static final int EXISTING_CHECK = 3000;
    private static final int BEFORE_BACK = 500;
    /** Po pytaniu klikniętym tuż po zapisie strona znowu się przeładowuje. */
    private static final int AFTER_QUESTION = 500;
    /** Pytanie o inną stawkę promocyjną po zapisie przychodzi w ciągu sekundy. */
    private static final int QUESTION_AFTER_SAVE = 1000;
    /** Tyle makro czeka na drugie takie pytanie (Zakup, potem Sprzedaż); tylko gdy przyszło pierwsze. */
    private static final int SECOND_QUESTION = 5000;
    /**
     * Najdłużej tyle makro czeka po zapisie artykułu na nową stronę (puste pole artykułu); potem idzie dalej mimo to.
     */
    private static final int NEW_PAGE = 15000;
    /** Na świeżo wczytanej stronie, zanim makro wpisze kolejny EAN. */
    private static final int AFTER_NEW_PAGE = 300;
    /** Okno o kodzie CN czeka tylko przy pustym albo zerowym VAT, więc może dłużej. */
    private static final int CN_DIALOG = 1000;
    /** Tyle makro czeka po EAN-ie na kod stawki w polu VAT; zwykle jest od razu. */
    private static final int VAT_LOAD = 2000;
    /** Tyle makro czeka na podpowiedziany początek zakupu, zanim wpisze go samo; wypełnione pole = bez czekania. */
    private static final int PURCHASE_START_LOAD = 1000;
    private static final Pattern CODE_LINE = Pattern.compile(
            Pattern.quote("WEBKEY|" + WINDOW + "|" + CODE_FIELD + "|^a") + "(\\d{1,10})" + Pattern.quote("{Tab}"));

    /** Artykuł promocji; {@code vatCode}: kod stawki w Mercalys (1 = 23%, 2 = 8%, 6 = 5%), pusty = nieznany. */
    public record Item(String ean, BigDecimal price, LocalDate dateTo, String vatCode) {
    }

    private PromoEntryMacro() {
    }

    /** Kod operacji jak kod taryfy pliku .PRO: cztery losowe cyfry i numer kafelka 01 (Ustaw promocje). */
    public static String randomCode() {
        return ThreadLocalRandom.current().nextInt(1000, 10000) + "01";
    }

    /** Nazwa operacji jak nazwa pliku .PRO: dzień początku i najpóźniejszego końca ({@code 29-1}). */
    public static String name(LocalDate start, LocalDate end) {
        return start.getDayOfMonth() + "-" + end.getDayOfMonth();
    }

    /** Kod stawki VAT w Mercalys z procentu; inny procent = brak. */
    public static String vatCode(BigDecimal percent) {
        if (percent == null) {
            return null;
        }
        return switch (percent.stripTrailingZeros().toPlainString()) {
            case "23" -> "1";
            case "8" -> "2";
            case "5" -> "6";
            default -> null;
        };
    }

    public static LocalDate end(List<Item> items) {
        return items.stream().map(Item::dateTo).max(LocalDate::compareTo).orElseThrow();
    }

    /** {@code start} pusty = zostaje dzisiejszy podpowiedziany przez Mercalys. */
    public static String build(String code, String name, LocalDate start, List<Item> items) {
        return build(code, name, start, items, false);
    }

    /**
     * {@code labelsAndTills}: po Powrót wydruk oczekujących etykiet i wysłanie cen na kasy (Ustaw promocje zdalnie), jak
     * na końcu makra zmiany ceny; wymaga odtwarzacza jak oczekujące etykiety.
     */
    public static String build(String code, String name, LocalDate start, List<Item> items, boolean labelsAndTills) {
        LocalDate end = end(items);
        List<String> out = new ArrayList<>();
        out.add("# Wprowadzanie promocji " + code + ": " + items.size() + " art." + (start != null ? ", od " + start : ""));
        out.add(ReportSaveMacro.OPEN_LINE);
        header(out, code, name, start, end, "");
        // Bez podanego początku operacja zaczyna się dziś (podpowiedź Mercalys).
        LocalDate purchaseStart = start != null ? start : LocalDate.now();
        for (int index = 0; index < items.size(); index++) {
            article(out, items.get(index), purchaseStart, index, items.size());
        }
        out.add(MacroSteps.END);
        out.add(lateQuestion());
        out.add("WEBWAIT|" + WINDOW + "|" + ARTICLE_FIELD + "||" + PAGE_TIMEOUT_MS);
        out.add("SLEEP|" + BEFORE_BACK);
        out.add(lateQuestion());
        out.add("WEBCLICK|" + WINDOW + "|" + BACK_BUTTON);
        out.add("WEBWAIT|" + WINDOW + "|" + CODE_FIELD + "||" + PAGE_TIMEOUT_MS);
        if (labelsAndTills) {
            out.add(PendingLabelsMacro.LABELS_LINE);
            out.add(PendingLabelsMacro.TILLS_LINE);
        }
        out.add("WINMIN|" + PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
    }

    /** Nagłówek operacji do Wpisz (ar-e074); wspólny z {@link ProImportMacro}. */
    static void header(List<String> out, String code, String name, LocalDate start, LocalDate end, String suffix) {
        out.add("WEBENSURE|" + WINDOW + "|" + MENU_ITEM + "|" + TARIFF_TAB);
        out.add("WEBCLICK|" + WINDOW + "|" + MENU_ITEM);
        out.add("WEBWAIT|" + WINDOW + "|" + CODE_FIELD + "||" + PAGE_TIMEOUT_MS);
        out.add("WEBKEY|" + WINDOW + "|" + CODE_FIELD + "|^a" + code + "{Tab}");
        // Operacja z tym kodem już jest: Usuń, Tak, kod od nowa.
        out.add("WEBIFVALUE|" + WINDOW + "|" + NAME_FIELD + "|\\S|" + FREE_CODE_LABEL + suffix + "|" + EXISTING_CHECK);
        out.add("WEBCLICK|" + WINDOW + "|" + DELETE_BUTTON);
        out.add("WEBWAIT|" + DIALOG + "|Oui|" + DELETE_TEXT + "|" + PAGE_TIMEOUT_MS);
        out.add("WEBCLICK|" + DIALOG + "|Oui");
        out.add("SLEEP|" + AFTER_SAVE);
        out.add("WEBWAIT|" + WINDOW + "|" + CODE_FIELD + "||" + PAGE_TIMEOUT_MS);
        out.add("WEBKEY|" + WINDOW + "|" + CODE_FIELD + "|^a" + code + "{Tab}");
        out.add("WEBVALUE|" + WINDOW + "|" + NAME_FIELD + "|^$|" + EXISTING_CHECK);
        out.add("LABEL|" + FREE_CODE_LABEL + suffix);
        out.add("WEBKEY|" + WINDOW + "|" + NAME_FIELD + "|^a" + name + "{Tab}");
        out.add("WEBKEY|" + WINDOW + "|" + TYPE_FIELD + "|^a" + TYPE + "{Tab}");
        // Po typie Mercalys przeładowuje stronę i podpowiada daty: klawisze wpisane w trakcie przepadają. Czekanie na
        // nową stronę, a gdy daty i tak się nie zgadzają, drugie podejście po kolejnej przerwie (jak w mercalys-macro.ts).
        out.add("SLEEP|" + AFTER_TYPE);
        dates(out, start, end);
        if (start != null) {
            out.add("WEBIFVALUE|" + WINDOW + "|" + START_FIELD + "|" + datePattern(start) + "|" + DATES_AGAIN_LABEL
                    + suffix + "|" + DATE_CHECK);
        }
        out.add("WEBIFVALUE|" + WINDOW + "|" + END_FIELD + "|" + datePattern(end) + "|" + DATES_AGAIN_LABEL + suffix + "|"
                + DATE_CHECK);
        out.add(jump(DATES_OK_LABEL + suffix));
        out.add("LABEL|" + DATES_AGAIN_LABEL + suffix);
        out.add("SLEEP|" + AFTER_TYPE);
        dates(out, start, end);
        out.add("LABEL|" + DATES_OK_LABEL + suffix);
        out.add("WEBVALUE|" + WINDOW + "|" + CODE_FIELD + "|^" + code + "$");
        out.add("WEBVALUE|" + WINDOW + "|" + TYPE_FIELD + "|^" + TYPE + "$");
        if (start != null) {
            out.add("WEBVALUE|" + WINDOW + "|" + START_FIELD + "|" + datePattern(start));
        }
        out.add("WEBVALUE|" + WINDOW + "|" + END_FIELD + "|" + datePattern(end));
        out.add("WEBCLICK|" + WINDOW + "|" + APPROVE_BUTTON);
        // Pytanie o inną stawkę promocyjną przed „Utworzyć zapis ?” albo po nim; WEBDIALOG zostawia od razu każde inne
        // okno z Tak, więc przed zapisem nie wydłuża makra.
        out.add("WEBDIALOG|" + DIALOG + "|" + QUESTIONS + "|Oui|" + LOSS_DIALOG_TIMEOUT_MS);
        out.add("WEBWAIT|" + DIALOG + "|Oui|" + CREATE_TEXT + "|" + PAGE_TIMEOUT_MS);
        out.add("WEBCLICK|" + DIALOG + "|Oui");
        out.add("WEBDIALOG|" + DIALOG + "|" + QUESTIONS + "|Oui|" + QUESTION_AFTER_SAVE);
        out.add("SLEEP|" + AFTER_QUESTION);
        out.add("WEBWAIT|" + WINDOW + "|" + ENTER_BUTTON + "||" + PAGE_TIMEOUT_MS);
        out.add("WEBCLICK|" + WINDOW + "|" + ENTER_BUTTON);
    }

    private static void dates(List<String> out, LocalDate start, LocalDate end) {
        out.add("WEBWAIT|" + WINDOW + "|" + START_FIELD + "||" + PAGE_TIMEOUT_MS);
        if (start != null) {
            out.add("WEBKEY|" + WINDOW + "|" + START_FIELD + "|^a" + mercalysDate(start) + "{Tab}");
            // Po wyjściu z pola początku Mercalys jeszcze go przelicza: pierwsza cyfra końca przepadała
            // (sklep 10023, 9.12.2026: 21226 zamiast 121226).
            out.add("SLEEP|" + BEFORE_END_DATE);
        }
        out.add("WEBKEY|" + WINDOW + "|" + END_FIELD + "|^a" + mercalysDate(end) + "{Tab}");
    }

    private static void article(List<String> out, Item item, LocalDate purchaseStart, int index, int count) {
        String price = item.price().setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
        String number = "_" + (index + 1);
        out.add(MacroSteps.step("EAN " + item.ean() + ", " + price + " zł do " + item.dateTo()));
        out.add("# Artykuł " + (index + 1) + "/" + count + ", EAN " + item.ean() + ": " + price + " do " + item.dateTo());
        out.add(lateQuestion());
        out.add("WEBWAIT|" + WINDOW + "|" + ARTICLE_FIELD + "||" + PAGE_TIMEOUT_MS);
        // Puste pole VAT przed EAN-em: jego wypełnienie znaczy, że artykuł się wczytał, więc stała przerwa jest zbędna.
        String enter = "WEBKEY|" + WINDOW + "|" + ARTICLE_FIELD + "|^a" + item.ean() + "{Enter}";
        out.add("WEBIFVALUE|" + WINDOW + "|" + VAT_FIELD + "|^[1-9]$|EAN_PUSTE" + number + "|0");
        out.add(enter);
        out.add("SLEEP|" + AFTER_EAN);
        out.add(jump("EAN_OK" + number));
        out.add("LABEL|EAN_PUSTE" + number);
        out.add(enter);
        out.add("LABEL|EAN_OK" + number);
        articleFields(out, item, purchaseStart, number);
        // Strona przeładowana w trakcie wpisywania gubi wpisy (sklep 10023, 23.12.2026: artykuł wczytany, pola puste, a
        // makro stanęło na końcu sprzedaży): po wczytaniu strony pola artykułu drugi raz.
        out.add("WEBIFVALUE|" + WINDOW + "|" + SALE_END_FIELD + "|" + datePattern(item.dateTo()) + "|POLA_PONOWNIE" + number
                + "|" + SALE_END_CHECK);
        out.add(jump("POLA_OK" + number));
        out.add("LABEL|POLA_PONOWNIE" + number);
        out.add("WEBWAIT|" + WINDOW + "|" + SALE_END_FIELD + "||" + PAGE_TIMEOUT_MS);
        out.add("SLEEP|" + AFTER_EAN);
        articleFields(out, item, purchaseStart, number + "_B");
        out.add("WEBVALUE|" + WINDOW + "|" + SALE_END_FIELD + "|" + datePattern(item.dateTo()));
        out.add("LABEL|POLA_OK" + number);
        out.add("WEBKEY|" + WINDOW + "|" + PRICE_FIELD + "|^a" + price + "{Enter}");
        // Najwyżej trzy: strata oraz inna stawka promocyjna zakupu i sprzedaży; „Utworzyć zapis ?” kończy czekanie od razu.
        for (int question = 0; question < 3; question++) {
            out.add("WEBDIALOG|" + DIALOG + "|" + QUESTIONS + "|Oui|" + LOSS_DIALOG_TIMEOUT_MS);
        }
        out.add("WEBWAIT|" + DIALOG + "|Oui|" + CREATE_TEXT + "|" + PAGE_TIMEOUT_MS);
        out.add("WEBCLICK|" + DIALOG + "|Oui");
        // Pytanie o inną stawkę promocyjną przychodzi też dopiero po „Utworzyć zapis ?” („…zamieniona przez tę, którą
        // potwierdzasz”), i to dwa razy: dla zakupu, a po Tak dla sprzedaży (skan 31.12.2026). Przerwa przed szukaniem,
        // bo jeszcze niezamknięte „Utworzyć zapis ?” od razu kończy czekanie; spóźnione łapie sprawdzenie przed kolejnym
        // artykułem i przed Powrót.
        String savedLabel = "ZAPISANE" + number;
        out.add("SLEEP|" + AFTER_QUESTION);
        out.add("IFDIALOG|" + DIALOG + "|" + QUESTIONS + "|Oui|" + savedLabel + "|" + QUESTION_AFTER_SAVE);
        out.add("SLEEP|" + AFTER_QUESTION);
        out.add("IFDIALOG|" + DIALOG + "|" + QUESTIONS + "|Oui|" + savedLabel + "|" + SECOND_QUESTION);
        out.add("SLEEP|" + AFTER_QUESTION);
        out.add("LABEL|" + savedLabel);
        // Stara strona z kodem zapisanego artykułu stoi jeszcze kilka sekund: EAN wpisany w nią przepadał razem
        // z kursorem (sklep 10023, 31.12.2026: ponad 4 s). Puste pole artykułu = nowa strona.
        String newPageLabel = "CZYSTE" + number;
        out.add("WEBIFVALUE|" + WINDOW + "|" + ARTICLE_FIELD + "|^0*$|" + newPageLabel + "|" + NEW_PAGE);
        out.add("LABEL|" + newPageLabel);
        out.add("SLEEP|" + AFTER_NEW_PAGE);
    }

    /** Stawka VAT, początek zakupu i koniec sprzedaży wczytanego artykułu; {@code suffix}: końcówka etykiet. */
    private static void articleFields(List<String> out, Item item, LocalDate purchaseStart, String suffix) {
        String vatLabel = "VAT_OK" + suffix;
        String fixLabel = "VAT_FIX" + suffix;
        String slowLabel = "WOLNO" + suffix;
        String typeLabel = "VAT_WPISZ" + suffix;
        String purchaseLabel = "ZAKUP_OK" + suffix;
        String purchaseFixLabel = "ZAKUP_FIX" + suffix;
        // Wczytany artykuł ma kod stawki w polu VAT: wtedy od razu dalej, bez czekania na okno, które przychodzi rzadko.
        // Pole puste albo z 0 = komunikat o kodzie CN albo artykuł jeszcze się wczytuje: Fermer, czekanie na podpowiedziany
        // początek zakupu i dopiero kod stawki artykułu; bez znanej stawki makro staje na sprawdzeniu pola, zamiast
        // zapisać promocję z VAT 0.
        out.add("WEBIFVALUE|" + WINDOW + "|" + VAT_FIELD + "|^[1-9]$|" + fixLabel + "|" + VAT_LOAD);
        out.add(jump(vatLabel));
        out.add("LABEL|" + fixLabel);
        out.add("WEBDIALOG|" + DIALOG + "|" + CN_TEXT + "|" + CN_CLOSE_BUTTON + "|" + CN_DIALOG);
        out.add("WEBIFVALUE|" + WINDOW + "|" + PURCHASE_START_FIELD + "|\\d|" + slowLabel + "|" + SLOW_ARTICLE);
        out.add("LABEL|" + slowLabel);
        out.add("WEBDIALOG|" + DIALOG + "|" + CN_TEXT + "|" + CN_CLOSE_BUTTON + "|0");
        out.add("WEBIFVALUE|" + WINDOW + "|" + VAT_FIELD + "|^[1-9]$|" + typeLabel + "|0");
        out.add(jump(vatLabel));
        out.add("LABEL|" + typeLabel);
        out.add(item.vatCode() != null ? "WEBKEY|" + WINDOW + "|" + VAT_FIELD + "|^a" + item.vatCode() + "{Tab}"
                : "# Brak stawki VAT artykułu w kartotece");
        out.add("WEBVALUE|" + WINDOW + "|" + VAT_FIELD + "|^[1-9]$");
        out.add("LABEL|" + vatLabel);
        out.add("SLEEP|" + AFTER_LOAD);
        // Komunikat przy stawce w polu („VAT … nie jest już dozwolony”): sprawdzenie bez czekania.
        out.add("WEBDIALOG|" + DIALOG + "|" + CN_TEXT + "|" + CN_CLOSE_BUTTON + "|0");
        // Pusty początek zakupu (rzadko, przy lagach): makro wpisuje początek operacji. Wypełnione pole = od razu dalej.
        out.add("WEBIFVALUE|" + WINDOW + "|" + PURCHASE_START_FIELD + "|\\d|" + purchaseFixLabel + "|"
                + PURCHASE_START_LOAD);
        out.add(jump(purchaseLabel));
        out.add("LABEL|" + purchaseFixLabel);
        out.add("WEBKEY|" + WINDOW + "|" + PURCHASE_START_FIELD + "|^a" + mercalysDate(purchaseStart) + "{Tab}");
        out.add("WEBVALUE|" + WINDOW + "|" + PURCHASE_START_FIELD + "|" + datePattern(purchaseStart));
        out.add("LABEL|" + purchaseLabel);
        out.add("WEBKEY|" + WINDOW + "|" + SALE_END_FIELD + "|^a" + mercalysDate(item.dateTo()) + "{Tab}");
    }

    /**
     * Wznowienie od artykułu, na którym makro stanęło. Początek makra zakłada operację od nowa (operację z tym kodem
     * usuwa), więc przy wznowieniu po pierwszym artykule otwiera tylko tę samą operację (ten sam kod) i przechodzi do
     * Wpisz; bez operacji w Mercalys makro staje na sprawdzeniu nazwy, zamiast zakładać pustą.
     */
    public static String resume(String macro, int done) {
        return MacroSteps.remaining(macro, done, PromoEntryMacro::openExisting);
    }

    /** Kod operacji z treści makra promocji ({@code null}, gdy go nie ma). */
    public static String code(String macro) {
        return (macro == null ? List.<String>of() : macro.lines().toList()).stream()
                .map(line -> CODE_LINE.matcher(line.strip())).filter(Matcher::matches).map(match -> match.group(1))
                .findFirst().orElse(null);
    }

    private static List<String> openExisting(List<String> head) {
        String code = code(String.join("\n", head));
        if (code == null) {
            throw new IllegalArgumentException("Makro promocji bez kodu operacji");
        }
        List<String> out = new ArrayList<>();
        out.add("# Wprowadzanie promocji " + code + ": wznowienie w istniejącej operacji");
        out.add(ReportSaveMacro.OPEN_LINE);
        out.add("WEBENSURE|" + WINDOW + "|" + MENU_ITEM + "|" + TARIFF_TAB);
        out.add("WEBCLICK|" + WINDOW + "|" + MENU_ITEM);
        out.add("WEBWAIT|" + WINDOW + "|" + CODE_FIELD + "||" + PAGE_TIMEOUT_MS);
        out.add("WEBKEY|" + WINDOW + "|" + CODE_FIELD + "|^a" + code + "{Tab}");
        out.add("WEBVALUE|" + WINDOW + "|" + NAME_FIELD + "|\\S|" + PAGE_TIMEOUT_MS);
        out.add("WEBWAIT|" + WINDOW + "|" + ENTER_BUTTON + "||" + PAGE_TIMEOUT_MS);
        out.add("WEBCLICK|" + WINDOW + "|" + ENTER_BUTTON);
        return out;
    }

    /** Spóźnione pytanie po zapisie poprzedniego artykułu: sprawdzenie bez czekania. */
    private static String lateQuestion() {
        return "WEBDIALOG|" + DIALOG + "|" + QUESTIONS + "|Oui|0";
    }

    /** Skok bez warunku: pola nie ma, więc WEBIFVALUE od razu przeskakuje (działa w każdym odtwarzaczu z LABEL). */
    static String jump(String label) {
        return "WEBIFVALUE|" + WINDOW + "|brak-pola|^$|" + label + "|0";
    }

    static String mercalysDate(LocalDate date) {
        return "%02d%02d%02d".formatted(date.getDayOfMonth(), date.getMonthValue(), date.getYear() % 100);
    }

    static String datePattern(LocalDate date) {
        return "^%02d/?%02d/?(20)?%02d$".formatted(date.getDayOfMonth(), date.getMonthValue(), date.getYear() % 100);
    }
}
