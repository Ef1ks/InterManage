package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.dataentry.component.CorrectionMacro;
import com.intermanage.backend.dataentry.component.CorrectionPlan;
import com.intermanage.backend.dataentry.dto.CorrectionDeliveryLine;

/**
 * Makro korekty z serwera ma te same polecenia co {@code buildCorrectionMacro} we froncie, bez pytania przed „Zakończ”
 * ({@code macro/correction-from-browser.txt}: wynik frontu dla tych samych pozycji, bez komentarzy i {@code ASK}),
 * a plan liczy pozycje jak {@code planCorrectionMacro}.
 */
class CorrectionMacroTests {

    @Test
    void sameStepsAsMacroFromBrowserWithoutQuestion() throws IOException {
        String macro = CorrectionMacro.build(List.of(
                new CorrectionMacro.Item("1076600", "0000012345678", new BigDecimal("1.5"), new BigDecimal("2.4949"),
                        true),
                new CorrectionMacro.Item("1076601", "5900000000002", new BigDecimal("1234"), BigDecimal.TEN, false),
                new CorrectionMacro.Item("1076600", "0000099999999", BigDecimal.ZERO, new BigDecimal("0.5"), false)),
                LocalDate.of(2026, 12, 7), "9", true);

        List<String> withoutComments = macro.lines().filter(line -> !line.startsWith("#")).toList();
        assertThat(withoutComments).containsExactlyElementsOf(expected());
        assertThat(macro).doesNotContain("ASK|").endsWith("\r\n");
        assertThat(macro.lines().findFirst()).hasValue("# Korekta bonu 1076600, 1076601: 3 poz.");
    }

    @Test
    void failedCorrectionIsRepeatedOnlyBeforeItWasClosed() {
        String macro = CorrectionMacro.build(List.of(
                new CorrectionMacro.Item("1152600", "0000099018320", BigDecimal.ONE, BigDecimal.ONE, true)),
                LocalDate.of(2026, 12, 31), "9", true);
        String stopped = "Pole straciło kursor.\n\nMakro zatrzymane na linii 216:\n";
        // Odtwarzacz wstawia numer okna w miejsce tytułu.
        assertThat(CorrectionMacro.mayBeClosed(macro, stopped
                + "WEBKEY|ahk_id 0x10320|txtZ6_CodeArticle_TxtBox|^a0000099018320{Enter}")).isFalse();
        assertThat(CorrectionMacro.mayBeClosed(macro, stopped + "WINOPEN|Mercalys ahk_exe Mercalys.exe|***"))
                .isFalse();
        assertThat(CorrectionMacro.mayBeClosed(macro, stopped
                + "WEBCLICK|ahk_id 0x10320|btnB3_Cloturer_LnkBouton")).isTrue();
        assertThat(CorrectionMacro.mayBeClosed(macro, stopped + "PDFPRINTALL|ahk_class AcrobatSDIWindow|20000"))
                .isTrue();
        assertThat(CorrectionMacro.mayBeClosed(macro, stopped + "WEBCLICK|Les Mousquetaires|Oui")).isTrue();
        assertThat(CorrectionMacro.mayBeClosed(macro, "Komputer się wyłączył")).isTrue();
        assertThat(CorrectionMacro.mayBeClosed(macro, null)).isTrue();

        assertThat(CorrectionMacro.again(macro, LocalDate.of(2027, 1, 2))).isEqualTo(CorrectionMacro.build(List.of(
                new CorrectionMacro.Item("1152600", "0000099018320", BigDecimal.ONE, BigDecimal.ONE, true)),
                LocalDate.of(2027, 1, 2), "9", true));
    }

    @Test
    void withoutPrintPdfIsOnlyClosed() {
        String macro = CorrectionMacro.build(List.of(
                new CorrectionMacro.Item("55", "5900000000002", BigDecimal.ONE, BigDecimal.ONE, true)),
                LocalDate.of(2026, 1, 2), "8", false);
        assertThat(macro.lines()).contains("WEBKEY|Mercalys|txdZ6_DateEcheance_TxtBox|^a020126{Tab}")
                .doesNotContain("PDFPRINTALL|ahk_class AcrobatSDIWindow|20000")
                .endsWith("WINCLOSEALL|ahk_class AcrobatSDIWindow|20000");
    }

    @Test
    void returnProtocolHasSupplierAndNoBonNumbers() {
        String macro = CorrectionMacro.build(List.of(
                new CorrectionMacro.Item("1076600", "0000012345678", new BigDecimal("3"), new BigDecimal("2.49"),
                        true)),
                LocalDate.of(2026, 12, 18), "10", "06713", false);
        List<String> lines = macro.lines().toList();
        assertThat(lines).contains("WEBKEY|Mercalys|lstZ2_TypeProtocole_TxtBox|^a10{Enter}",
                "WEBKEY|Mercalys|lstZ8_Fournisseur_TxtBox|^a06713{Enter}",
                "WEBVALUE|Mercalys|lstZ8_Fournisseur_TxtBox|^0*6713$",
                "WEBKEY|Mercalys|txtZ6_CodeArticle_TxtBox|^a0000012345678{Enter}", "SLEEP|800",
                "WEBKEY|Mercalys|txnZ9_Quantite_TxtBox|^a3{Enter}",
                "WEBKEY|Mercalys|txpZ16_PAUnitaireHT_TxtBox|^a2,49");
        assertThat(lines).noneMatch(line -> line.startsWith("WEBKEY|Mercalys|txtZ19_NumBL_TxtBox"));
        assertThat(lines.indexOf("WEBKEY|Mercalys|lstZ8_Fournisseur_TxtBox|^a06713{Enter}"))
                .isLessThan(lines.indexOf("WEBCLICK|Mercalys|btnB4_Valider_LnkBouton"));
        assertThatThrownBy(() -> CorrectionMacro.build(List.of(new CorrectionMacro.Item("12", "5900000000002",
                BigDecimal.ONE, BigDecimal.ONE, true)), LocalDate.of(2026, 1, 2), "10", null, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void bonOlderThanEighteenMonthsGoesByReturnProtocol() {
        LocalDate today = LocalDate.of(2026, 12, 18);
        assertThat(CorrectionMacro.isReturnBon(LocalDate.of(2025, 6, 17), today)).isTrue();
        assertThat(CorrectionMacro.isReturnBon(LocalDate.of(2025, 6, 18), today)).isFalse();
        assertThat(CorrectionMacro.isReturnBon(null, today)).isFalse();
    }

    @Test
    void returnsTakeReturnedQuantityAndBonPriceAndSkipPriceOnlyChanges() {
        CorrectionPlan.Item lessDelivered = new CorrectionPlan.Item("55", "5900000000001", "0000012345678", "MLEKO",
                new BigDecimal("10"), new BigDecimal("2.49"), new BigDecimal("7"), new BigDecimal("2.39"), false,
                false);
        CorrectionPlan.Item cheaper = new CorrectionPlan.Item("55", "5900000000002", null, "SER", new BigDecimal("4"),
                new BigDecimal("9.99"), new BigDecimal("4"), new BigDecimal("8.99"), false, false);
        CorrectionPlan.Returns returns = CorrectionPlan.returns(List.of(lessDelivered, cheaper));
        assertThat(returns.items()).singleElement().satisfies(item -> {
            assertThat(item.quantity()).isEqualByComparingTo("3");
            assertThat(item.price()).isEqualByComparingTo("2.49");
        });
        assertThat(returns.skipped()).containsExactly(cheaper);
    }

    @Test
    void refusesValuesThatWouldBreakTheMacro() {
        assertThat(CorrectionMacro.problem(new CorrectionMacro.Item("12|WINOPEN", "5900000000002", BigDecimal.ONE,
                BigDecimal.ONE, true))).startsWith("Niedozwolony numer bonu");
        assertThat(CorrectionMacro.problem(new CorrectionMacro.Item("12", "ABC", BigDecimal.ONE, BigDecimal.ONE,
                true))).startsWith("Niedozwolony kod");
        assertThat(CorrectionMacro.problem(new CorrectionMacro.Item("12", "5900000000002", new BigDecimal("-1"),
                BigDecimal.ONE, true))).startsWith("Niedozwolona ilość");
        assertThatThrownBy(() -> CorrectionMacro.build(List.of(new CorrectionMacro.Item("12", "5900000000002",
                BigDecimal.ONE, BigDecimal.ONE, true)), LocalDate.of(2026, 1, 2), "5", false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void planWithBeforeRowsTakesStateAfterCorrectionAndItm8FromBon() {
        CorrectionDeliveryLine line = new CorrectionDeliveryLine("12345678", "5900000000001", "MLEKO", null,
                new BigDecimal("10"), new BigDecimal("2.49"), "12345678", "5900000000001");
        CorrectionPlan.Result plan = CorrectionPlan.plan(List.of(
                row("5900000000001", "8", "2.49", "10", "2.49"),
                // bez zmian: pomijana
                row("5900000000009", "3", "1.00", "3", "1.00")),
                true, List.of(new CorrectionPlan.Bon("1076600", List.of(line))));

        assertThat(plan.problems()).isEmpty();
        assertThat(plan.unchanged()).isEqualTo(1);
        assertThat(plan.items()).singleElement().satisfies(item -> {
            assertThat(item.code()).isEqualTo("0000012345678");
            assertThat(item.quantity()).isEqualByComparingTo("8");
            assertThat(item.price()).isEqualByComparingTo("2.49");
            assertThat(item.bonDiffers()).isFalse();
            assertThat(item.macroItem().waitForPrice()).isTrue();
        });
    }

    @Test
    void planWithDifferencesAddsToBonAndFlagsArticleOutsideBon() {
        CorrectionDeliveryLine line = new CorrectionDeliveryLine("12345678", "5900000000001", "MLEKO", null,
                new BigDecimal("10"), new BigDecimal("2.49"), "12345678", "5900000000001");
        CorrectionPlan.Result plan = CorrectionPlan.plan(List.of(
                row("5900000000001", "-2", "2.49", null, null),
                row("5900000000077", "-1", "3.00", null, null)),
                false, List.of(new CorrectionPlan.Bon("1076600", List.of(line))));

        assertThat(plan.items()).singleElement().satisfies(item -> {
            assertThat(item.quantity()).isEqualByComparingTo("8");
            assertThat(item.price()).isEqualByComparingTo("2.49");
        });
        assertThat(plan.problems()).singleElement()
                .satisfies(problem -> assertThat(problem.reason()).isEqualTo("Tego artykułu nie ma na bonie"));
    }

    @Test
    void planMarksBonDifferentFromInvoiceBeforeCorrection() {
        CorrectionDeliveryLine line = new CorrectionDeliveryLine("12345678", "5900000000001", "MLEKO", null,
                new BigDecimal("12"), new BigDecimal("2.49"), "12345678", "5900000000001");
        CorrectionPlan.Result plan = CorrectionPlan.plan(List.of(row("5900000000001", "8", "2.49", "10", "2.49")),
                true, List.of(new CorrectionPlan.Bon("1076600", List.of(line))));
        assertThat(plan.items()).singleElement().satisfies(item -> assertThat(item.bonDiffers()).isTrue());
    }

    private static CorrectionPlan.Row row(String ean, String quantity, String price, String beforeQuantity,
            String beforePrice) {
        return new CorrectionPlan.Row(ean, false, null, "Artykuł " + ean, new BigDecimal(quantity),
                new BigDecimal(price), beforeQuantity == null ? null : new BigDecimal(beforeQuantity),
                beforePrice == null ? null : new BigDecimal(beforePrice));
    }

    private static List<String> expected() throws IOException {
        try (InputStream in = CorrectionMacroTests.class.getResourceAsStream("/macro/correction-from-browser.txt")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
    }
}
