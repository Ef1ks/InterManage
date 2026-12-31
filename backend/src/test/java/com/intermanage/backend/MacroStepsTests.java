package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.agent.component.PendingLabelsMacro;
import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.promotion.component.PromoEntryMacro;

class MacroStepsTests {

    private static final String MACRO = String.join("\r\n",
            "# Kody MEA: 3",
            "WINOPEN|Mercalys",
            "WEBCLICK|Mercalys|lista",
            MacroSteps.step("kod MEA 1"),
            "WEBKEY|Mercalys|pole|^a1{Enter}",
            "LABEL|mea-1",
            MacroSteps.step("kod MEA 2"),
            "WEBKEY|Mercalys|pole|^a2{Enter}",
            "LABEL|mea-2",
            MacroSteps.step("kod\r\nMEA 3"),
            "WEBKEY|Mercalys|pole|^a3{Enter}",
            "LABEL|mea-3",
            MacroSteps.END,
            "WINMIN|Mercalys") + "\r\n";

    @Test
    void countsAndNamesSteps() {
        assertThat(MacroSteps.count(MACRO)).isEqualTo(3);
        assertThat(MacroSteps.names(MACRO)).containsExactly("kod MEA 1", "kod MEA 2", "kod MEA 3");
        assertThat(MacroSteps.count("# bez kroków\r\nWINOPEN|Mercalys\r\n")).isZero();
    }

    @Test
    void remainingKeepsStartAndEndOfMacro() {
        assertThat(MacroSteps.remaining(MACRO, 0)).isEqualTo(MACRO);
        assertThat(MacroSteps.remaining(MACRO, 2)).isEqualTo(String.join("\r\n",
                "# Kody MEA: 3",
                "WINOPEN|Mercalys",
                "WEBCLICK|Mercalys|lista",
                "#STEP|kod MEA 3",
                "WEBKEY|Mercalys|pole|^a3{Enter}",
                "LABEL|mea-3",
                MacroSteps.END,
                "WINMIN|Mercalys") + "\r\n");
        assertThatThrownBy(() -> MacroSteps.remaining(MACRO, 3)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void promotionResumesInSameOperationWithoutCreatingItAgain() {
        LocalDate end = LocalDate.of(2026, 12, 20);
        String macro = PromoEntryMacro.build("123401", "3-20", null, List.of(
                new PromoEntryMacro.Item("5900000000011", new BigDecimal("4.99"), end, "1"),
                new PromoEntryMacro.Item("5900000000028", new BigDecimal("2.49"), end, "6"),
                new PromoEntryMacro.Item("5900000000035", new BigDecimal("9.99"), end, null)));
        assertThat(MacroSteps.count(macro)).isEqualTo(3);
        assertThat(PromoEntryMacro.code(macro)).isEqualTo("123401");
        // Błąd na pierwszym artykule: całe makro, operacja zakładana od nowa (ten sam kod).
        assertThat(PromoEntryMacro.resume(macro, 0)).isEqualTo(macro);

        String resumed = PromoEntryMacro.resume(macro, 2);
        assertThat(resumed)
                .startsWith("# Wprowadzanie promocji 123401: wznowienie w istniejącej operacji\r\n")
                .contains("WEBKEY|Mercalys|lstZ1_CodeOp_TxtBox|^a123401{Tab}\r\n"
                        + "WEBVALUE|Mercalys|txtZ2_LibelleOp_TxtBox|\\S|30000\r\n"
                        + "WEBWAIT|Mercalys|btnB2_Saisir_LnkBouton||30000\r\n"
                        + "WEBCLICK|Mercalys|btnB2_Saisir_LnkBouton\r\n"
                        + "#STEP|EAN 5900000000035")
                // Bez usuwania operacji, nagłówka i wcześniejszych artykułów.
                .doesNotContain("btnB3_Supprimer_LnkBouton", "btnB6_Valider_LnkBouton", "5900000000011",
                        "5900000000028")
                .endsWith("#ENDSTEPS\r\n" + macro.substring(macro.indexOf("#ENDSTEPS\r\n") + "#ENDSTEPS\r\n".length()));
        assertThat(MacroSteps.count(resumed)).isEqualTo(1);
        assertThat(PromoEntryMacro.code(resumed)).isEqualTo("123401");
    }

    @Test
    void promotionFromSetupPrintsPendingLabelsAndSendsTillsAlsoAfterResume() {
        LocalDate end = LocalDate.of(2026, 12, 31);
        String macro = PromoEntryMacro.build("567801", "21-31", LocalDate.of(2026, 12, 21), List.of(
                new PromoEntryMacro.Item("5900000000011", new BigDecimal("4.99"), end, "1"),
                new PromoEntryMacro.Item("5900000000028", new BigDecimal("2.49"), end, "2")), true);
        // Po Powrót do nagłówka operacji: etykiety, kasy i Mercalys na pasek zadań.
        assertThat(macro.indexOf("btnB1_Retour_LnkBouton")).isLessThan(macro.indexOf(PendingLabelsMacro.LABELS_LINE));
        assertThat(macro).contains(PendingLabelsMacro.LABELS_LINE + "\r\n" + PendingLabelsMacro.TILLS_LINE
                + "\r\nWINMIN|");
        assertThat(PromoEntryMacro.resume(macro, 1)).contains(PendingLabelsMacro.LABELS_LINE,
                PendingLabelsMacro.TILLS_LINE);
        // Kolektor i asystent: bez zmian, etykiety i kasy robi potem automat.
        assertThat(PromoEntryMacro.build("567801", "21-31", null, List.of(
                new PromoEntryMacro.Item("5900000000011", new BigDecimal("4.99"), end, "1"))))
                .doesNotContain(PendingLabelsMacro.LABELS_LINE, PendingLabelsMacro.TILLS_LINE);
    }

    /** Sklep 10023, 23.12.2026: strona przeładowana w trakcie wpisywania zgubiła wpisy i makro stanęło. */
    @Test
    void promotionFillsArticleAgainWhenPageReloadedWhileTyping() {
        LocalDate end = LocalDate.of(2026, 12, 31);
        String macro = PromoEntryMacro.build("230601", "23-31", LocalDate.of(2026, 12, 23), List.of(
                new PromoEntryMacro.Item("8000300395860", new BigDecimal("9.99"), end, "1"),
                new PromoEntryMacro.Item("5900000000028", new BigDecimal("2.49"), end, null)));
        List<String> lines = macro.lines().toList();
        // Koniec sprzedaży wpisywany drugi raz, cena dopiero po sprawdzeniu.
        assertThat(lines.stream().filter("WEBKEY|Mercalys|txdZ12_FinVentePDV_TxtBox|^a311226{Tab}"::equals)).hasSize(4);
        assertThat(macro).contains("WEBVALUE|Mercalys|txdZ12_FinVentePDV_TxtBox|^31/?12/?(20)?26$\r\n"
                + "LABEL|POLA_OK_1\r\nWEBKEY|Mercalys|txpZ25_PrixPromoPDV_TxtBox|^a9,99{Enter}");
        // Odtwarzacz szuka etykiety tylko poniżej przeskoku; każda jest w makrze raz.
        List<String> labels = lines.stream().filter(line -> line.startsWith("LABEL|")).toList();
        assertThat(labels).doesNotHaveDuplicates();
        for (int index = 0; index < lines.size(); index++) {
            if (lines.get(index).startsWith("WEBIFVALUE|")) {
                String[] parts = lines.get(index).split("\\|");
                assertThat(lines.subList(index + 1, lines.size())).contains("LABEL|" + parts[parts.length - 2]);
            }
        }
    }

    /** Skan 31.12.2026: po „Utworzyć zapis ?” dwa pytania o inną promocję tego dnia, dla zakupu i dla sprzedaży. */
    @Test
    void promotionConfirmsBothConflictQuestionsAfterSave() {
        String macro = PromoEntryMacro.build("523501", "31-31", null, List.of(new PromoEntryMacro.Item("7166144",
                new BigDecimal("0.99"), LocalDate.of(2026, 12, 31), "6")));
        String question = "IFDIALOG|Les Mousquetaires|ze strat;stawki promocyjnej|Oui|ZAPISANE_1|";
        assertThat(macro).contains("WEBWAIT|Les Mousquetaires|Oui|Utworzy|30000\r\nWEBCLICK|Les Mousquetaires|Oui\r\n"
                + "SLEEP|500\r\n" + question + "1000\r\nSLEEP|500\r\n" + question + "5000\r\nSLEEP|500\r\n"
                + "LABEL|ZAPISANE_1\r\n");
    }

    /** Sklep 10023, 31.12.2026: kolejny EAN wpisany w starą stronę, która przeładowywała się po zapisie ponad 4 s. */
    @Test
    void promotionWaitsForNewPageBeforeNextArticle() {
        LocalDate end = LocalDate.of(2026, 12, 31);
        String macro = PromoEntryMacro.build("268101", "31-31", null, List.of(
                new PromoEntryMacro.Item("5902476000483", new BigDecimal("1.19"), end, "6"),
                new PromoEntryMacro.Item("5906519004230", new BigDecimal("1.29"), end, "6")));
        String wait = "WEBIFVALUE|Mercalys|txtZ8_CodeArticle_TxtBox|^0*$|CZYSTE_%d|15000\r\nLABEL|CZYSTE_%d\r\nSLEEP|300\r\n";
        assertThat(macro)
                .contains("LABEL|ZAPISANE_1\r\n" + wait.formatted(1, 1) + "#STEP|EAN 5906519004230")
                // Po ostatnim artykule też: Powrót kliknięty na starej stronie przepadłby tak samo.
                .contains("LABEL|ZAPISANE_2\r\n" + wait.formatted(2, 2) + "#ENDSTEPS");
    }

    @Test
    void resultTakesDoneLineOffMessage() {
        MacroSteps.Result result = MacroSteps.result("#DONE|2\nZatrzymane na kroku 3 z 3: kod MEA 3.\nBrak okna");
        assertThat(result.done()).isEqualTo(2);
        assertThat(result.message()).isEqualTo("Zatrzymane na kroku 3 z 3: kod MEA 3.\nBrak okna");
        // Agent dokleja swoje problemy na końcu, a sam #DONE też bywa całym opisem.
        assertThat(MacroSteps.result("#DONE|0").message()).isNull();
        assertThat(MacroSteps.result("#DONE|0").done()).isZero();
        assertThat(MacroSteps.result("Błąd makra").done()).isNull();
        assertThat(MacroSteps.result(null).message()).isNull();
    }
}
