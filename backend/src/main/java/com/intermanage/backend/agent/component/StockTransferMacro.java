package com.intermanage.backend.agent.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.importguide.component.ReportSaveMacro;

/**
 * Przesunięcie stanu w Mercalys (St.Mag., st-e041): EAN i ilość każdego artykułu (minus = ze stanu, plus = na stan),
 * przycisk przeniesienia, Tak przy zmianie stanu i odpowiedź na pytanie o wydruk. To samo co „Przeniesienie” ze schowka
 * ({@code transfer-macro.ts}); ekran i identyfikatory zmieniamy w obu miejscach.
 *
 * <p>Z wydrukiem PDF z danymi transakcji idzie do drukarki i się zamyka (otwarty zostawałby na komputerze, przy którym
 * nikogo nie ma), bez wydruku makro odpowiada Nie i PDF-a nie ma. Drukowanie jest już po kroku potwierdzenia, żeby
 * kłopot z PDF-em nie podważał przeniesienia.
 *
 * <p>Mercalys przenosi wartość FIFO artykułów na minusie na artykuły na plusie tej samej operacji, więc pary z asystenta
 * idą osobnymi operacjami, a gratisy (jeden na minusie, kilka na plusie) jedną. Operacja to {@value #STEPS} kroki ({@link MacroSteps}): wpisanie (do pytania „Czy chcesz
 * zmienić stan…”) i potwierdzenie. Puszczona drugi raz przeniosłaby stan podwójnie, więc po błędzie w drugim kroku nie
 * wiadomo, czy stan się zmienił ({@link #progress}).
 */
public final class StockTransferMacro {

    /** Kroki jednej operacji: wpisanie i potwierdzenie. */
    public static final int STEPS = 2;
    public static final int MAX_ITEMS = 300;
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("99999");

    private static final String WINDOW = "Mercalys";
    private static final String DIALOG = "Les Mousquetaires";
    private static final String STOCK_TAB = "mnTp_STOCK";
    private static final String MENU_ITEM = "mnTv_STOCK_st-e041_TransfertDeStock";
    private static final String EAN_FIELD = "txtZ1_CodeArticle_TxtBox";
    private static final String QUANTITY_FIELD = "txnZ2_Quantite_TxtBox";
    private static final String TRANSFER_BUTTON = "btnB4_TranfertStock_LnkBouton";
    private static final String CONFIRM_TEXT = "zmieni";
    private static final String PRINT_TEXT = "wydrukowa";
    private static final String PDF_WINDOW = "ahk_class AcrobatSDIWindow";
    private static final int PDF_TIMEOUT_MS = 30000;
    private static final int PAGE_TIMEOUT_MS = 30000;
    /** Po kliku w menu na otwartym już ekranie: bez przerwy kod trafiłby na starą stronę. */
    private static final int AFTER_MENU_MS = 1500;
    /**
     * Po wczytaniu strony z następnym polem. Samej przerwy nie wystarczy: 30.12.2026 Mercalys zapisywał ilość prawie 3 s
     * i następny kod szedł w starą stronę, dlatego najpierw czekamy na nową.
     */
    private static final int AFTER_PAGE_MS = 300;
    private static final String PRINT_LINE = "PDFPRINTALL|" + PDF_WINDOW + "|" + PDF_TIMEOUT_MS;
    private static final Pattern EAN = Pattern.compile("\\d{1,13}");

    /** Artykuł operacji; ilość na minusie schodzi ze stanu. */
    public record Item(String ean, BigDecimal quantity) {
    }

    /** Czy operacja zmieniła stan: {@code UNKNOWN} = makro stanęło po potwierdzeniu albo komputer przestał odpowiadać. */
    public enum Progress {
        DONE, NOT_DONE, UNKNOWN
    }

    private StockTransferMacro() {
    }

    /** Każdy element listy to osobne przesunięcie w Mercalys; {@code print}: drukuje dane transakcji i zamyka PDF. */
    public static String build(List<List<Item>> transfers, boolean print) {
        List<String> out = new ArrayList<>();
        out.add("# Przeniesienie stanów: " + transfers.size());
        out.add(ReportSaveMacro.OPEN_LINE);
        if (print) {
            // PDF otwarty wcześniej nie ma iść do drukarki razem z przeniesieniem.
            out.add("WINCLOSEALL|" + PDF_WINDOW + "|0");
        }
        for (int index = 0; index < transfers.size(); index++) {
            List<Item> items = transfers.get(index);
            String number = (index + 1) + " z " + transfers.size();
            out.add(MacroSteps.step("wpisanie artykułów, przeniesienie " + number));
            if (print && index > 0) {
                out.add(PRINT_LINE);
            }
            out.add("WEBENSURE|" + WINDOW + "|" + MENU_ITEM + "|" + STOCK_TAB);
            out.add("WEBCLICK|" + WINDOW + "|" + MENU_ITEM);
            out.add("SLEEP|" + AFTER_MENU_MS);
            out.add("WEBWAIT|" + WINDOW + "|" + EAN_FIELD + "||" + PAGE_TIMEOUT_MS);
            for (Item item : items) {
                String problem = problem(item);
                if (problem != null) {
                    throw new IllegalArgumentException(problem);
                }
                out.add("WEBMARK|" + WINDOW + "|" + EAN_FIELD);
                out.add("WEBKEY|" + WINDOW + "|" + EAN_FIELD + "|^a" + item.ean() + "{Enter}");
                out.add("WEBRELOAD|" + WINDOW + "|" + EAN_FIELD + "|" + PAGE_TIMEOUT_MS);
                out.add("SLEEP|" + AFTER_PAGE_MS);
                out.add("WEBKEY|" + WINDOW + "|" + QUANTITY_FIELD + "|^a" + decimal(item.quantity()) + "{Enter}");
                // Przyjęta ilość czyści pole kodu; bez tego makro staje, zamiast zgubić pozycję.
                out.add("WEBVALUE|" + WINDOW + "|" + EAN_FIELD + "|^$|" + PAGE_TIMEOUT_MS);
                out.add("SLEEP|" + AFTER_PAGE_MS);
            }
            out.add("WEBCLICK|" + WINDOW + "|" + TRANSFER_BUTTON);
            out.add("WEBWAIT|" + DIALOG + "|Oui|" + CONFIRM_TEXT + "|" + PAGE_TIMEOUT_MS);
            out.add(MacroSteps.step("potwierdzenie, przeniesienie " + number));
            out.add("WEBCLICK|" + DIALOG + "|Oui");
            out.add("WEBWAIT|" + DIALOG + "|Oui|" + PRINT_TEXT + "|" + PAGE_TIMEOUT_MS);
            out.add("WEBCLICK|" + DIALOG + "|" + (print ? "Oui" : "Non"));
            out.add("SLEEP|" + AFTER_MENU_MS);
        }
        out.add(MacroSteps.END);
        if (print) {
            out.add(PRINT_LINE);
        }
        out.add("WINMIN|" + ReportSaveMacro.PROGRAM_WINDOW);
        return String.join("\r\n", out) + "\r\n";
    }

    /** Dlaczego Mercalys nie przyjmie pozycji; {@code null} = jest dobra. */
    public static String problem(Item item) {
        if (item.ean() == null || !EAN.matcher(item.ean()).matches()) {
            return "Kod " + item.ean() + " nie zmieści się w polu Mercalys (do 13 cyfr)";
        }
        BigDecimal quantity = item.quantity();
        if (quantity == null || quantity.signum() == 0 || quantity.stripTrailingZeros().scale() > 3
                || quantity.abs().compareTo(MAX_QUANTITY) > 0) {
            return "Ilość przy kodzie " + item.ean() + " musi być różna od zera, najwyżej 99999, do 3 miejsc po "
                    + "przecinku";
        }
        return null;
    }

    /**
     * Stan operacji po nieudanym makrze. {@code position}: miejsce operacji w makrze od 1; {@code stepsDone}: skończone
     * kroki ({@code null} = nie wiadomo); {@code started}: makro ruszyło na komputerze.
     */
    public static Progress progress(int position, Integer stepsDone, boolean started) {
        if (!started) {
            return Progress.NOT_DONE;
        }
        if (stepsDone == null) {
            return Progress.UNKNOWN;
        }
        int confirmed = position * STEPS;
        return stepsDone >= confirmed ? Progress.DONE
                : stepsDone == confirmed - 1 ? Progress.UNKNOWN : Progress.NOT_DONE;
    }

    private static String decimal(BigDecimal value) {
        return value.setScale(3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString().replace('.', ',');
    }
}
