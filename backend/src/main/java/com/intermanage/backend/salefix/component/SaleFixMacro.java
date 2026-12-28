package com.intermanage.backend.salefix.component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.intermanage.backend.agent.component.PendingLabelsMacro;
import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.importguide.component.ReportSaveMacro;
import com.intermanage.backend.product.component.PendingProduct;

/**
 * Naprawa karty artykułu w Mercalys, składana przez serwer (makro {@code SALE_FIX}): towar czyta się na sztuki zamiast
 * na wagę albo nie przechodzi przez kasę.
 *
 * <p>Każdy artykuł: Karta Artykułu po EAN-ie (karta musi mieć jego ITM8). Kod VAT 0: Taryfy Sprzed., dwuklik w taryfę
 * z ceną z karty, stawka VAT, Zatwierdź i ponowne wczytanie karty. Potem Rodzaj sprz. (na wagę 2 = tradycyjny, na
 * sztuki 1 = samoobsługa, z „Tak” na pytanie o zmianę typu sprzedaży), jednostka miary (kg, L albo sztuki, z wagą) i Przejście
 * na kasy (2 = podać cenę, 4 = waga), wpisywane tylko, gdy na karcie jest coś innego, Zatwierdź i sprawdzenie na
 * wczytanej od nowa karcie. Na końcu „Kod EAN13” ({@link #multicodes}): kasa bierze jednostkę sprzedaży z multikodu,
 * więc towar na wagę ma tam mieć kg przy każdym kodzie, a na sztuki szt. Numeru sztuk w Mercalys nie znamy, więc makro
 * czyta go na początku z artykułu, który jest na sztuki ({@link #pieceUnit}). Kod z numerem PLU dostaje też Typ PLU
 * (2 = na wagę, 1 = na sztuki), bo według niego nalicza waga; numer PLU i Karta PLU zostają. Przejście 1 (blokada) zmienia się tylko
 * przy {@link Item#unblock()}. Zablokowanie artykułu ({@link Item#blocks()}) wpisuje tylko Przejście na kasy 1.
 * Makro sprawdza pola przed zmianą, więc puszczone drugi raz niczego nie psuje.
 * Na końcu oczekujące etykiety i ceny na kasy.
 *
 * <p>Każdy artykuł zostawia w podsumowaniu linie {@code Ustawiono}, {@code Pominięto} albo {@code Bez zmian}
 * ({@link #outcomes}). Wyrażenia i opisy nie mogą mieć kreski {@code |}: rozdziela pola linii makra.
 */
public final class SaleFixMacro {

    private static final String WINDOW = "Mercalys";
    private static final String DIALOG = "Les Mousquetaires";
    /** Tylko okna komunikatów (DialogAlert z „Fermer”). */
    private static final String ALERT = "okno dialogowe strony";
    private static final int PAGE_TIMEOUT_MS = 30_000;
    private static final int LOAD_TIMEOUT_MS = 15_000;
    private static final int CHECK_MS = 500;
    private static final int FIELD_MS = 5_000;
    private static final int AFTER_CONFIRM_MS = 1_500;
    private static final int OPTIONAL_DIALOG_MS = 3_000;

    // Karta Artykułu (ar-e001).
    private static final String ARTICLE_TAB = "mnTp_ARTICLE";
    private static final String ARTICLE_MENU = "mnTv_ARTICLE_ar-e001_FicheArticle";
    private static final String CARD_EAN = "txtZ4_CodeEAN_TxtBox";
    private static final String CARD_ITM8 = "txtZ1_CodeITM_TxtBox";
    private static final String CARD_NAME = "txtZ6_Libelle_TxtBox";
    private static final String CARD_SALE_TYPE = "lstZ12_TypeVente_TxtBox";
    private static final String CARD_UNIT = "lstZ28_Unite_TxtBox";
    private static final String CARD_WEIGHT = "txnZ26_PoidsVolume_TxtBox";
    private static final String CARD_TILL = "lstZ43_PassageCaisse_TxtBox";
    private static final String CARD_VAT = "lstZ22_CodeTVA_TxtBox";
    private static final String CARD_PRICE = "txmZ25_PrixVente_TxtBox";
    private static final String CARD_APPROVE = "btnB6_Valider_LnkBouton";
    private static final String SALES_TARIFFS = "BanniereTarifVente_LnkAviso";
    private static final String EAN_CODES = "lnkZ4_CodeEAN_LnkAviso";
    private static final String RESET = "btnB2_RAZ_LnkBouton";
    private static final String BACK = "btnB1_Retour_LnkBouton";
    // Karta EAN (ar-e005): szczegóły są puste, dopóki nie wybierze się kodu z listy.
    private static final String EAN_GRID = "dgDetail";
    private static final String EAN_DETAIL = "txtZ02_CodeEAN_TxtBox";
    private static final String EAN_UNIT = "lstZ05_Unite_TxtBox";
    private static final String EAN_PLU = "txtZ12_CodePLU_TxtBox";
    private static final String EAN_PLU_TYPE = "lstZ16_TypePLU_TxtBox";
    private static final String HAS_PLU = "^\\s*0*[1-9]\\d{0,3}\\s*$";
    private static final int WEIGHED_PLU_TYPE = 2;
    private static final int PIECE_PLU_TYPE = 1;
    private static final String EAN_APPROVE = "btnB4_Valider_LnkBouton";
    private static final String KEEP_QUESTION = "zachowa";
    private static final String PRIORITY_VAR = "PRIO";
    private static final int KG = 2;
    private static final int LITRE = 3;
    /** {@link Item#unitCode()} dla sztuk: numer zna dopiero makro. */
    public static final int PIECE_UNIT = 0;
    /** Numer sztuk na Karcie Artykułu i na Karcie EAN. */
    private static final String CARD_PIECE_VAR = "SZTKARTA";
    private static final String EAN_PIECE_VAR = "SZTKOD";
    /** Dowolny numer poza znanymi: 2 = kg, 3 = L, 10 = A.Wa. */
    private static final String PIECE_PATTERN = "^\\s*(?!0*2\\s*$)(?!0*3\\s*$)(?!0*10\\s*$)0*[1-9]\\d?\\s*$";
    // Taryfy Sprzed. (ar-e003): pola są puste, dopóki nie wybierze się taryfy z listy.
    private static final String TARIFF_GRID = "dgDetail";
    private static final String TARIFF_FROM = "txdZ3_DateDebut_TxtBox";
    private static final String TARIFF_VAT = "lstZ5_TVA_TxtBox";
    private static final String TARIFF_PRICE = "txmZ20_PdvPrixVente_TxtBox";
    private static final String TARIFF_APPROVE = "btnB4_Valider_LnkBouton";

    private static final String HISTORY_QUESTION = "historii";
    /** „Uwaga, modyfikacja typu sprzedaży ma wpływ na sposób…”: wyskakuje zaraz po zmianie pola. */
    private static final String SALE_TYPE_QUESTION = "modyfikacja typu";
    private static final String SAVE_QUESTIONS = "zachowa;Utworzy;stratami;" + SALE_TYPE_QUESTION;
    private static final String PRICE_QUESTIONS = "Minimalna cena;ze strat;stawki promocyjnej";
    private static final String LEAVE_QUESTIONS = "zachowa;zapis";
    private static final String PRICE_VAR = "CENA";
    private static final String ZERO = "^\\s*0*\\s*$";
    private static final int BLOCKED = 1;

    private static final String SET = "Ustawiono ";
    private static final String SKIPPED = "Pominięto ";
    private static final String SAME = "Bez zmian ";
    private static final Pattern OUTCOME_LINE = Pattern.compile("^(Ustawiono|Pominięto|Bez zmian) (\\d+)(?:: (.+))?$",
            Pattern.MULTILINE);

    /**
     * Artykuł do naprawy. {@code saleType}: Rodzaj sprz. (2 = tradycyjny, 1 = samoobsługa; pusty = nie sprawdzać).
     * {@code unitCode}: jednostka miary karty (2 = kg, 3 = L, {@link #PIECE_UNIT} = sztuki; pusta = nie sprawdzać)
     * z {@code netContent}; {@code tillCode}: przejście do wpisania, gdy na karcie nie ma żadnego
     * z {@code tillAllowed}; {@code vatCode}: stawka na wypadek VAT-u 0 (pusta = nieznana). {@code weighed}: na wagę,
     * inaczej na sztuki; {@code codes}: kody z multikodów, których jednostkę sprzedaży makro sprawdza.
     */
    public record Item(String itm8, String ean, String name, boolean weighed, Integer saleType, Integer unitCode,
            BigDecimal netContent, int tillCode, List<Integer> tillAllowed, Integer vatCode, boolean unblock,
            List<String> codes) {

        /** Blokada sprzedaży: samo Przejście na kasy 1, bez VAT-u, jednostek i multikodów. */
        public boolean blocks() {
            return tillCode == BLOCKED;
        }
    }

    /** Artykuł, który w kartotece i w multikodach jest na sztuki: z niego makro czyta numer tej jednostki. */
    public record Piece(String itm8, String ean) {
    }

    /** Wynik artykułu: co makro ustawiło i czego nie zrobiło; oba puste = karta była dobra. */
    public record Outcome(List<String> changes, List<String> problems) {
    }

    private SaleFixMacro() {
    }

    /** {@code pieces}: wzory jednostki sztuk; bez nich makro kod na kg przy towarze na sztuki tylko zgłasza. */
    public static String build(List<Item> items, List<Piece> pieces) {
        List<String> out = new ArrayList<>();
        out.add("# Naprawa kart artykułów: " + items.size());
        out.add(ReportSaveMacro.OPEN_LINE);
        out.add(web("WEBENSURE", ARTICLE_MENU, ARTICLE_TAB));
        out.add(web("WEBCLICK", ARTICLE_MENU));
        out.add("SLEEP|" + AFTER_CONFIRM_MS);
        // Przed krokami, więc wznowione makro też zna numer.
        out.addAll(pieceUnit(pieces));
        for (int index = 0; index < items.size(); index++) {
            out.addAll(steps(items.get(index), index + 1, items.size(), !pieces.isEmpty()));
        }
        out.add(MacroSteps.END);
        out.add(PendingLabelsMacro.LABELS_LINE);
        out.add(PendingLabelsMacro.TILLS_LINE);
        out.add("WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
    }

    /**
     * Numer sztuk z karty i z kodu pierwszego artykułu, który nadal jest na sztuki. Gdy żaden, makro staje, zanim cokolwiek
     * zmieni.
     */
    private static List<String> pieceUnit(List<Piece> pieces) {
        List<String> out = new ArrayList<>();
        if (pieces.isEmpty()) {
            return out;
        }
        String known = "sztuki-znane";
        out.add("# Numer jednostki sztuk z artykułu, który jest na sztuki");
        for (int index = 0; index < pieces.size(); index++) {
            Piece piece = pieces.get(index);
            String suffix = "wzor" + (index + 1);
            String next = "nastepny-" + suffix;
            String back = "powrot-" + suffix;
            out.addAll(openCard(piece.ean(), piece.itm8(), suffix, next));
            out.add(web("WEBIFVALUE", CARD_UNIT, PIECE_PATTERN, next, CHECK_MS));
            out.add(web("WEBREAD", CARD_UNIT, CARD_PIECE_VAR, PIECE_PATTERN, FIELD_MS));
            out.add(web("WEBCLICK", EAN_CODES));
            out.add(closeAlert());
            out.add(web("WEBWAIT", EAN_DETAIL, "", PAGE_TIMEOUT_MS));
            out.add(web("WEBIFDBLROW", EAN_GRID, key(piece.ean()), back, LOAD_TIMEOUT_MS));
            out.add(web("WEBIFVALUE", EAN_DETAIL, is("0*" + key(piece.ean())), back, LOAD_TIMEOUT_MS));
            out.add(web("WEBIFVALUE", EAN_UNIT, PIECE_PATTERN, back, FIELD_MS));
            out.add(web("WEBREAD", EAN_UNIT, EAN_PIECE_VAR, PIECE_PATTERN, FIELD_MS));
            out.addAll(leaveCodes());
            out.addAll(clearCard("k-" + suffix));
            out.add(jump(known, ""));
            out.add("LABEL|" + back);
            out.addAll(leaveCodes());
            out.add("LABEL|" + next);
            out.addAll(clearCard("n-" + suffix));
        }
        out.add("STOP|Nie udało się odczytać numeru jednostki „szt”: żaden sprawdzony artykuł nie jest w Mercalys na "
                + "sztuki. Żadna karta nie została zmieniona.");
        out.add("LABEL|" + known);
        return out;
    }

    private static List<String> leaveCodes() {
        return List.of(
                web("WEBCLICK", BACK),
                dialog("WEBDIALOG", LEAVE_QUESTIONS, "Non", AFTER_CONFIRM_MS),
                web("WEBWAIT", RESET, "", PAGE_TIMEOUT_MS));
    }

    private static List<String> steps(Item item, int number, int count, boolean pieceKnown) {
        String card = key(item.itm8());
        String vatReady = "vat-jest-" + card;
        String edit = "zmiana-" + card;
        String notSaved = "nie-zapisana-" + card;
        String noCard = "brak-karty-" + card;
        String multicodes = "multikody-" + card;
        String clear = "czysc-" + card;
        String till = "0*[" + item.tillAllowed().stream().map(String::valueOf).collect(Collectors.joining()) + "]";
        boolean pieceUnit = item.unitCode() != null && item.unitCode() == PIECE_UNIT;
        String unitValue = item.unitCode() == null || pieceUnit && !pieceKnown ? null
                : pieceUnit ? "%" + CARD_PIECE_VAR + "%" : String.valueOf(item.unitCode());
        String unit = unitValue == null ? null : "0*" + unitValue;
        // Paczka z gramaturą: sama jednostka może być dobra, a waga dalej 1 po towarze na wagę.
        String weight = unit == null || item.weighed() || pieceUnit ? null : decimalPattern(item.netContent());
        String type = item.saleType() == null ? null : "0*" + item.saleType();
        List<String> out = new ArrayList<>();
        out.add(MacroSteps.step("karta " + card));
        out.add("# " + number + "/" + count + ": " + item.name() + " (ITM8 " + card + ")");
        out.addAll(openCard(item, "a-" + card, noCard));

        // VAT przed zapisem karty: z VAT-em 0 Mercalys może jej nie przyjąć.
        if (!item.blocks()) {
            out.add(web("WEBIFVALUE", CARD_VAT, ZERO, vatReady, CHECK_MS));
            if (item.vatCode() == null) {
                out.add(jump(vatReady, SKIPPED + card
                        + ": kod VAT na karcie to 0, a stawki nie znamy, wpisz ją w taryfie sprzedaży"));
            } else {
                out.addAll(tariffVat(item, card, vatReady, noCard));
            }
            out.add("LABEL|" + vatReady);
        }

        if (type != null) {
            out.add(web("WEBIFVALUE", CARD_SALE_TYPE, is(type), edit, CHECK_MS));
        }
        if (unit != null) {
            out.add(web("WEBIFVALUE", CARD_UNIT, is(unit), edit, CHECK_MS));
        }
        if (weight != null) {
            out.add(web("WEBIFVALUE", CARD_WEIGHT, weight, edit, CHECK_MS));
        }
        out.add(web("WEBIFVALUE", CARD_TILL, is(till), edit, CHECK_MS));
        out.add(jump(multicodes, SAME + card));
        out.add("LABEL|" + edit);
        if (!item.unblock()) {
            String open = "bez-blokady-" + card;
            out.add(web("WEBIFVALUE", CARD_TILL, is("0*" + BLOCKED), open, CHECK_MS));
            out.add(jump(clear, SKIPPED + card
                    + ": Przejście na kasy to 1 (blokada), a artykuł nie ma rotacji i sprzedaży"));
            out.add("LABEL|" + open);
        }
        // Rodzaj sprzedaży pierwszy: Mercalys może po nim zmienić inne pola, a te makro sprawdza dopiero niżej.
        if (type != null) {
            String typeReady = "rodzaj-jest-" + card;
            out.add(web("WEBIFVALUE", CARD_SALE_TYPE, isNot(type), typeReady, CHECK_MS));
            out.add(web("WEBKEY", CARD_SALE_TYPE, "^a" + item.saleType() + "{Tab}"));
            out.add(dialog("WEBDIALOG", SALE_TYPE_QUESTION, "Oui", FIELD_MS));
            out.add(web("WEBVALUE", CARD_SALE_TYPE, is(type), FIELD_MS));
            out.add("LABEL|" + typeReady);
        }
        if (unit != null) {
            String unitReady = "jednostka-jest-" + card;
            out.add(web("WEBIFVALUE", CARD_UNIT, isNot(unit), unitReady, CHECK_MS));
            out.add(web("WEBKEY", CARD_UNIT, "^a" + unitValue + "{Tab}"));
            out.add(web("WEBVALUE", CARD_UNIT, is(unit), FIELD_MS));
            out.add(web("WEBKEY", CARD_WEIGHT, "^a" + decimal(item.netContent()) + "{Tab}"));
            out.add(web("WEBVALUE", CARD_WEIGHT, decimalPattern(item.netContent()), FIELD_MS));
            out.add("LABEL|" + unitReady);
        }
        if (weight != null) {
            String weightReady = "waga-jest-" + card;
            out.add(web("WEBIFVALUE", CARD_WEIGHT, "^(?!" + weight.substring(1) + ")", weightReady, CHECK_MS));
            out.add(web("WEBKEY", CARD_WEIGHT, "^a" + decimal(item.netContent()) + "{Tab}"));
            out.add(web("WEBVALUE", CARD_WEIGHT, weight, FIELD_MS));
            out.add("LABEL|" + weightReady);
        }
        String tillReady = "przejscie-jest-" + card;
        out.add(web("WEBIFVALUE", CARD_TILL, isNot(till), tillReady, CHECK_MS));
        out.add(web("WEBKEY", CARD_TILL, "^a" + item.tillCode() + "{Tab}"));
        out.add(web("WEBVALUE", CARD_TILL, is("0*" + item.tillCode()), FIELD_MS));
        out.add("LABEL|" + tillReady);
        out.add(web("WEBVALUE", identity(item.ean(), item.itm8()), is("0*" + card)));
        out.add(web("WEBCLICK", CARD_APPROVE));
        out.add(closeAlert());
        out.add(dialog("WEBDIALOG", SAVE_QUESTIONS, "Oui", OPTIONAL_DIALOG_MS));
        out.add(dialog("WEBDIALOG", SAVE_QUESTIONS, "Oui", AFTER_CONFIRM_MS));
        out.add(closeAlert());
        out.add("SLEEP|" + AFTER_CONFIRM_MS);

        // O zapisie świadczy dopiero karta wczytana od nowa.
        out.addAll(clearCard("b-" + card));
        out.addAll(openCard(item, "c-" + card, noCard));
        if (type != null) {
            out.add(web("WEBIFVALUE", CARD_SALE_TYPE, is(type), notSaved, FIELD_MS));
        }
        if (unit != null) {
            out.add(web("WEBIFVALUE", CARD_UNIT, is(unit), notSaved, FIELD_MS));
        }
        if (weight != null) {
            out.add(web("WEBIFVALUE", CARD_WEIGHT, weight, notSaved, FIELD_MS));
        }
        out.add(web("WEBIFVALUE", CARD_TILL, is(till), notSaved, FIELD_MS));
        out.add(jump(multicodes, SET + card + ": " + described(item, unit != null)));
        out.add("LABEL|" + notSaved);
        out.add(jump(clear, SKIPPED + card + ": Mercalys nie zapisał zmian na karcie, popraw ją ręcznie"));
        out.add("LABEL|" + noCard);
        out.add(jump(clear, SKIPPED + card + ": po kodzie " + key(item.ean()) + " nie otworzyła się karta artykułu"));
        out.add("LABEL|" + multicodes);
        out.addAll(multicodes(item, card, clear, pieceKnown));
        out.add("LABEL|" + clear);
        out.addAll(clearCard("d-" + card));
        return out;
    }

    /**
     * Jednostka sprzedaży kodów na Karcie EAN: najpierw kod priorytetowy z karty, potem kody z multikodów (kodu, którego
     * na liście nie ma, makro nie rusza). Towar na wagę dostaje kg, na sztuki szt (kod na litry zostaje), a bez numeru
     * sztuk makro tylko zgłasza kod na kg. Towar na wagę w litrach zostaje bez sprawdzania.
     */
    private static List<String> multicodes(Item item, String card, String clear,
            boolean pieceKnown) {
        if (item.blocks() || item.weighed() && (item.unitCode() == null || item.unitCode() != KG)) {
            return List.of();
        }
        String noList = "brak-kodow-" + card;
        List<String> out = new ArrayList<>();
        out.add("# Jednostka sprzedaży w multikodach");
        out.add(web("WEBREAD", CARD_EAN, PRIORITY_VAR, "^\\s*\\d{8,14}\\s*$", FIELD_MS));
        out.add(web("WEBCLICK", EAN_CODES));
        out.add(closeAlert());
        out.add(web("WEBIFVALUE", EAN_DETAIL, "^\\s*\\d*\\s*$", noList, LOAD_TIMEOUT_MS));
        out.addAll(codeUnit(item, card, "%" + PRIORITY_VAR + "%", "prio", LOAD_TIMEOUT_MS, pieceKnown));
        for (String code : item.codes().stream().map(SaleFixMacro::key).distinct().toList()) {
            out.addAll(codeUnit(item, card, code, code, AFTER_CONFIRM_MS, pieceKnown));
        }
        out.addAll(leaveCodes());
        out.add(jump(clear, ""));
        out.add("LABEL|" + noList);
        out.add(jump(clear, SKIPPED + card + ": nie otworzyła się lista kodów EAN, sprawdź jednostkę sprzedaży "
                + "w multikodach ręcznie"));
        return out;
    }

    /** Jeden kod z listy: jednostka i, gdy ma numer PLU, Typ PLU; zapis potwierdza wiersz otwarty jeszcze raz. */
    private static List<String> codeUnit(Item item, String card, String ean, String id, int rowTimeoutMs,
            boolean pieceKnown) {
        String suffix = card + "-" + id;
        String next = "kod-dalej-" + suffix;
        String failed = "kod-zle-" + suffix;
        String detail = is("0*" + ean);
        String kg = "0*" + KG;
        List<String> out = new ArrayList<>();
        out.add(web("WEBIFDBLROW", EAN_GRID, ean, next, rowTimeoutMs));
        out.add(web("WEBIFVALUE", EAN_DETAIL, detail, failed, LOAD_TIMEOUT_MS));
        if (!item.weighed() && !pieceKnown) {
            out.add(web("WEBIFVALUE", EAN_UNIT, is(kg), next, CHECK_MS));
            out.add("LABEL|" + failed);
            out.add(jump(next, SKIPPED + card + ": kod " + ean + " ma w multikodach jednostkę kg albo nie dał się "
                    + "otworzyć, ustaw mu sztuki ręcznie"));
            out.add("LABEL|" + next);
            return out;
        }
        String value = item.weighed() ? String.valueOf(KG) : "%" + EAN_PIECE_VAR + "%";
        String name = item.weighed() ? "kg" : "szt";
        String unit = "0*" + value;
        // Kod na litry przy towarze na sztuki zostaje.
        String wrongUnit = isNot(unit) + (item.weighed() ? "" : "(?!\\s*0*" + LITRE + "\\s*$)");
        String goodUnit = "^(?!" + wrongUnit.substring(1) + ")";
        int pluType = item.weighed() ? WEIGHED_PLU_TYPE : PIECE_PLU_TYPE;
        String goodType = is("0*" + pluType);
        String unitReady = "kod-jednostka-" + suffix;
        String save = "kod-zapis-" + suffix;
        String noPlu = "kod-bez-plu-" + suffix;
        out.add(web("WEBIFVALUE", EAN_UNIT, wrongUnit, unitReady, CHECK_MS));
        out.add(web("WEBKEY", EAN_UNIT, "^a" + value + "{Tab}"));
        out.add(web("WEBIFVALUE", EAN_UNIT, is(unit), failed, FIELD_MS));
        // Typ PLU bez numeru PLU Mercalys odrzuca, więc tylko na kodzie, który go ma.
        out.add(web("WEBIFVALUE", EAN_PLU, HAS_PLU, save, CHECK_MS));
        out.addAll(typePlu(pluType, goodType, failed));
        out.add(jump(save, ""));
        out.add("LABEL|" + unitReady);
        out.add(web("WEBIFVALUE", EAN_PLU, HAS_PLU, next, CHECK_MS));
        out.add(web("WEBIFVALUE", EAN_PLU_TYPE, isNot("0*" + pluType), next, CHECK_MS));
        out.addAll(typePlu(pluType, goodType, failed));
        out.add("LABEL|" + save);
        out.add(web("WEBIFVALUE", EAN_UNIT, goodUnit, failed, CHECK_MS));
        out.add(web("WEBIFVALUE", EAN_DETAIL, detail, failed, CHECK_MS));
        out.add(web("WEBCLICK", EAN_APPROVE));
        // Tylko zmiana istniejącego kodu; „Utworzyć zapis?” znaczyłoby, że to nie ten wiersz.
        out.add("IFDIALOG|" + DIALOG + "|" + KEEP_QUESTION + "|Oui|" + failed + "|" + LOAD_TIMEOUT_MS);
        out.add("SLEEP|" + AFTER_CONFIRM_MS);
        out.add(closeAlert());
        out.add(web("WEBIFDBLROW", EAN_GRID, ean, failed, LOAD_TIMEOUT_MS));
        out.add("SLEEP|" + AFTER_CONFIRM_MS);
        out.add(web("WEBIFVALUE", EAN_DETAIL, detail, failed, LOAD_TIMEOUT_MS));
        out.add(web("WEBIFVALUE", EAN_UNIT, goodUnit, failed, FIELD_MS));
        out.add(web("WEBIFVALUE", EAN_PLU, HAS_PLU, noPlu, CHECK_MS));
        out.add(web("WEBIFVALUE", EAN_PLU_TYPE, goodType, failed, FIELD_MS));
        out.add(jump(next, SET + card + ": kod " + ean + " na " + name + " w multikodach, Typ PLU " + pluType));
        out.add("LABEL|" + noPlu);
        out.add(jump(next, SET + card + ": kod " + ean + " na " + name + " w multikodach"));
        out.add("LABEL|" + failed);
        out.add(closeAlert());
        out.add(dialog("WEBDIALOG", LEAVE_QUESTIONS + ";Utworzy", "Non", CHECK_MS));
        out.add(jump(next, SKIPPED + card + ": kod " + ean + " nie zmienił się w multikodach na " + name
                + ", popraw go ręcznie"));
        out.add("LABEL|" + next);
        return out;
    }

    private static List<String> typePlu(int type, String goodType, String failed) {
        return List.of(
                web("WEBKEY", EAN_PLU_TYPE, "^a" + type + "{Tab}"),
                web("WEBIFVALUE", EAN_PLU_TYPE, goodType, failed, FIELD_MS));
    }

    /** EAN i Enter; karta bez nazwy albo z innym ITM8 = {@code noCard}. Komunikaty przy otwarciu są zamykane. */
    private static List<String> openCard(Item item, String suffix, String noCard) {
        return openCard(item.ean(), item.itm8(), suffix, noCard);
    }

    private static List<String> openCard(String ean, String itm8, String suffix, String noCard) {
        String loaded = "wczytana-" + suffix;
        return List.of(
                // Po ITM8: EAN z kartoteki mógł tymczasem przejść na inny artykuł.
                web("WEBWAIT", identity(ean, itm8), "", PAGE_TIMEOUT_MS),
                web("WEBKEY", identity(ean, itm8), "^a" + key(itm8) + "{Enter}"),
                // Pytanie o historię albo komunikat (kody CN, VAT) wstrzymują wczytanie karty.
                web("WEBIFVALUE", CARD_NAME, "\\S", loaded, LOAD_TIMEOUT_MS),
                "LABEL|" + loaded,
                dialog("WEBDIALOG", HISTORY_QUESTION, "Non", CHECK_MS),
                closeAlert(),
                closeAlert(),
                web("WEBIFVALUE", CARD_NAME, "\\S", noCard, FIELD_MS),
                web("WEBIFVALUE", identity(ean, itm8), is("0*" + key(itm8)), noCard, FIELD_MS));
    }

    /** Pole, po którym poznaje się kartę: artykuł sprzed raportu kartoteki nie ma u nas ITM8, więc jego EAN. */
    private static String identity(String ean, String itm8) {
        return PendingProduct.isPending(itm8, ean) ? CARD_EAN : CARD_ITM8;
    }

    /** ZER. (na pustej karcie jest wyłączony). */
    private static List<String> clearCard(String suffix) {
        String empty = "pusta-" + suffix;
        return List.of(
                web("WEBIFVALUE", CARD_NAME, "\\S", empty, CHECK_MS),
                web("WEBCLICK", RESET),
                dialog("WEBDIALOG", LEAVE_QUESTIONS, "Non", CHECK_MS),
                web("WEBVALUE", CARD_NAME, "^\\s*$", PAGE_TIMEOUT_MS),
                "LABEL|" + empty);
    }

    /**
     * Taryfy Sprzed.: dwuklik w wiersz z ceną z karty (obowiązująca taryfa), stawka tylko, gdy taryfa ma VAT 0 i tę
     * samą cenę, Zatwierdź, Powrót i karta wczytana od nowa, bo dopiero ona pokazuje, czy VAT się zapisał.
     */
    private static List<String> tariffVat(Item item, String card, String vatReady, String noCard) {
        String noPrice = "vat-bez-ceny-" + card;
        String wrongRow = "vat-inna-taryfa-" + card;
        String stillZero = "vat-dalej-zero-" + card;
        String back = "vat-powrot-" + card;
        String vat = is("0*" + item.vatCode());
        String price = is("%" + PRICE_VAR + "%");
        List<String> out = new ArrayList<>();
        out.add(web("WEBIFVALUE", CARD_PRICE, "^\\s*(?!0+,0+\\s*$)\\d+,\\d{2}\\s*$", noPrice, CHECK_MS));
        out.add(web("WEBREAD", CARD_PRICE, PRICE_VAR, "^\\s*\\d+,\\d{2}\\s*$", FIELD_MS));
        out.add(web("WEBCLICK", SALES_TARIFFS));
        out.add(web("WEBWAIT", TARIFF_VAT, "", PAGE_TIMEOUT_MS));
        out.add(web("WEBIFDBLROW", TARIFF_GRID, "%" + PRICE_VAR + "%", wrongRow, LOAD_TIMEOUT_MS));
        out.add(web("WEBIFVALUE", TARIFF_PRICE, price, wrongRow, LOAD_TIMEOUT_MS));
        out.add(web("WEBIFVALUE", TARIFF_FROM, "\\d", wrongRow, FIELD_MS));
        out.add(web("WEBIFVALUE", TARIFF_VAT, ZERO, wrongRow, CHECK_MS));
        out.add(web("WEBKEY", TARIFF_VAT, "^a" + item.vatCode() + "{Tab}"));
        out.add(web("WEBIFVALUE", TARIFF_VAT, vat, wrongRow, FIELD_MS));
        // Stawka nie może przeliczyć ceny.
        out.add(web("WEBIFVALUE", TARIFF_PRICE, price, wrongRow, FIELD_MS));
        out.add(web("WEBCLICK", TARIFF_APPROVE));
        out.add(dialog("WEBDIALOG", PRICE_QUESTIONS, "Oui", OPTIONAL_DIALOG_MS));
        out.add(dialog("WEBDIALOG", SAVE_QUESTIONS, "Oui", LOAD_TIMEOUT_MS));
        out.add("SLEEP|" + AFTER_CONFIRM_MS);
        out.add(closeAlert());
        out.addAll(leaveTariffs());
        out.addAll(clearCard("e-" + card));
        out.addAll(openCard(item, "f-" + card, noCard));
        out.add(web("WEBIFVALUE", CARD_VAT, vat, stillZero, FIELD_MS));
        out.add(jump(vatReady, SET + card + ": kod VAT " + item.vatCode() + " w taryfie sprzedaży"));
        out.add("LABEL|" + stillZero);
        out.add(jump(vatReady, SKIPPED + card + ": po zapisie taryfy kod VAT na karcie jest inny niż "
                + item.vatCode() + ", sprawdź go ręcznie"));
        out.add("LABEL|" + noPrice);
        out.add(jump(vatReady, SKIPPED + card + ": kod VAT na karcie to 0, ale artykuł nie ma ceny sprzedaży"));

        out.add("LABEL|" + wrongRow);
        out.add(jump(back, SKIPPED + card + ": kod VAT na karcie to 0, a makro nie znalazło taryfy z ceną z karty "
                + "i VAT-em 0"));
        out.add("LABEL|" + back);
        out.addAll(leaveTariffs());
        out.addAll(clearCard("g-" + card));
        out.addAll(openCard(item, "h-" + card, noCard));
        return out;
    }

    private static List<String> leaveTariffs() {
        return List.of(
                web("WEBCLICK", BACK),
                dialog("WEBDIALOG", LEAVE_QUESTIONS, "Non", AFTER_CONFIRM_MS),
                web("WEBWAIT", RESET, "", PAGE_TIMEOUT_MS));
    }

    /** Co po zapisie jest na karcie; przy kilku dobrych przejściach makro mogło zostawić dotychczasowe. */
    private static String described(Item item, boolean unitSet) {
        String till = item.tillAllowed().size() > 1 ? "Przejście na kasy dobre"
                : "Przejście na kasy " + item.tillCode();
        String type = item.saleType() == null ? "" : "Rodzaj sprz. " + (item.saleType() == 2 ? "tradycyjny, " : "samoobsługa, ");
        return !unitSet ? type + "Przejście na kasy " + item.tillCode()
                : type + "jednostka " + (item.unitCode() == PIECE_UNIT ? "szt." : (item.weighed() ? "" : decimal(item.netContent()) + " ")
                        + (item.unitCode() == KG ? "kg" : "L")) + ", " + till;
    }

    /** Wyniki artykułów z podsumowania makra (klucz: ITM8 bez zer wiodących). */
    public static Map<String, Outcome> outcomes(String message) {
        Map<String, Outcome> result = new LinkedHashMap<>();
        Matcher matcher = OUTCOME_LINE.matcher(message == null ? "" : message.replace("\r", ""));
        while (matcher.find()) {
            Outcome outcome = result.computeIfAbsent(matcher.group(2),
                    key -> new Outcome(new ArrayList<>(), new ArrayList<>()));
            if (matcher.group(3) != null) {
                List<String> found = matcher.group(1).equals(SKIPPED.strip()) ? outcome.problems() : outcome.changes();
                // Kod priorytetowy makro sprawdza dwa razy: z karty i z listy multikodów.
                if (!found.contains(matcher.group(3).strip())) {
                    found.add(matcher.group(3).strip());
                }
            }
        }
        return result;
    }

    /** Kod bez znaków spoza cyfr i bez zer wiodących. */
    public static String key(String code) {
        return code == null ? "" : code.replaceAll("\\D", "").replaceFirst("^0+", "");
    }

    private static String is(String value) {
        return "^\\s*" + value + "\\s*$";
    }

    private static String isNot(String value) {
        return "^(?!\\s*" + value + "\\s*$)";
    }

    /** Liczba jak w polu Mercalys: przecinek dziesiętny, bez zbędnych zer. */
    private static String decimal(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    /** Po wyjściu z pola Mercalys dopisuje zera („0,750”). */
    private static String decimalPattern(BigDecimal value) {
        String[] parts = value.stripTrailingZeros().toPlainString().split("\\.");
        return is("0*" + parts[0].replaceFirst("^0+", "")
                + (parts.length == 1 ? "([,.]0*)?" : "[,.]" + parts[1] + "0*"));
    }

    private static String closeAlert() {
        return "WEBDIALOG|" + ALERT + "|*|Fermer|" + CHECK_MS;
    }

    /** Bezwarunkowy przeskok z wpisem do podsumowania: okna o takim numerze nigdy nie ma. */
    private static String jump(String label, String note) {
        return "WEBIFSEEN|ahk_id 1|brak|" + label + "|0" + (note.isEmpty() ? "" : "|" + note);
    }

    private static String web(String command, Object... args) {
        return line(command, WINDOW, args);
    }

    private static String dialog(String command, Object... args) {
        return line(command, DIALOG, args);
    }

    private static String line(String command, String window, Object... args) {
        StringBuilder line = new StringBuilder(command).append('|').append(window);
        for (Object arg : args) {
            line.append('|').append(arg);
        }
        return line.toString();
    }
}
