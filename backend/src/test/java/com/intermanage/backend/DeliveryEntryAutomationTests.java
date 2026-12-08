package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.dataentry.component.ArticleName;
import com.intermanage.backend.dataentry.component.Measure;
import com.intermanage.backend.intake.component.DepositCheck;
import com.intermanage.backend.intake.component.DepositMacro;
import com.intermanage.backend.intake.component.PackCount;

/**
 * Automaty przyjęcia dostaw bez bazy: liczba sztuk z nazwy pozycji, skracanie nazwy nowego artykułu, kaucja z faktury
 * kontra karty artykułów i makro kaucji.
 */
class DeliveryEntryAutomationTests {

    private static final List<DepositCheck.Kind> KINDS = List.of(
            new DepositCheck.Kind((short) 70, "KAUCJA PUSZKA METALOWA", new BigDecimal("0.50")),
            new DepositCheck.Kind((short) 80, "KAUCJA BUTELKA PET", new BigDecimal("0.50")),
            new DepositCheck.Kind((short) 92, "KAUCJA BUTELKA SZKLANA", new BigDecimal("1.00")));

    @Test
    void packCountComesFromInvoiceNameWhenItIsUnambiguous() {
        assertThat(PackCount.fromName("BATON PRINCE POLO 35G 32SZT")).isEqualTo(32);
        assertThat(PackCount.fromName("WODA ZYWIEC 1,5L X6")).isEqualTo(6);
        assertThat(PackCount.fromName("JOGURT 12X150G")).isEqualTo(12);
        assertThat(PackCount.fromName("CHRUPKI A'24 80G")).isEqualTo(24);
        assertThat(PackCount.fromName("MLEKO 3,2% /12/")).isEqualTo(12);
        assertThat(PackCount.fromName("MLEKO UHT 1L")).isNull();
        assertThat(PackCount.fromName("SOK 6X1L 12SZT")).isNull();
        assertThat(PackCount.fromName("PAPIER X1")).isNull();
    }

    @Test
    void longNameIsShortenedKeepingTheMeasure() {
        Measure measure = Measure.parse("400G");
        String fitted = ArticleName.fit("JOGURT NATURALNY GESTY KREMOWY WIEJSKI 400G", measure, 30);
        assertThat(fitted).hasSizeLessThanOrEqualTo(30).endsWith(" 400G").startsWith("JOGU").contains("NATU.");
        assertThat(ArticleName.fit("CHLEB 350G", Measure.parse("350G"), 30)).isEqualTo("CHLEB 350G");
        assertThat(ArticleName.fit("ABCDEFGHIJKLMNOPQRSTUVWXYZABCDEFGHIJ", null, 30)).hasSize(30);
    }

    @Test
    void depositMatchesInvoiceWithNewCanAndCatalogBottle() {
        List<DepositCheck.Item> items = List.of(
                new DepositCheck.Item(1, true, (short) 80, new BigDecimal("6"), "WODA 1,5L", false),
                new DepositCheck.Item(2, false, null, new BigDecimal("24"), "PIWO PUSZKA 0,5L", true),
                new DepositCheck.Item(3, true, null, new BigDecimal("10"), "CHLEB 350G", false));
        DepositCheck.Result result = DepositCheck.check(items, KINDS, new BigDecimal("15.00"));
        assertThat(result.problem()).isNull();
        assertThat(result.toSet()).isEqualTo(Map.of(2, (short) 70));
        assertThat(result.expected()).isEqualByComparingTo("15.00");
    }

    @Test
    void depositMismatchGoesToVerification() {
        List<DepositCheck.Item> items = List.of(
                new DepositCheck.Item(1, true, (short) 80, new BigDecimal("6"), "WODA 1,5L", false));
        DepositCheck.Result result = DepositCheck.check(items, KINDS, new BigDecimal("1.00"));
        assertThat(result.problem()).contains("1,00").contains("3,00");
        assertThat(DepositCheck.check(List.of(), KINDS, BigDecimal.ZERO).problem()).isNull();
    }

    @Test
    void catalogArticleWithoutDepositCodeIsFixedWhenSumNeedsIt() {
        List<DepositCheck.Item> items = List.of(
                new DepositCheck.Item(1, true, null, new BigDecimal("12"), "NAPOJ COLA PUSZ 330ML", false));
        DepositCheck.Result result = DepositCheck.check(items, KINDS, new BigDecimal("6.00"));
        assertThat(result.problem()).isNull();
        assertThat(result.toSet()).isEqualTo(Map.of(1, (short) 70));
    }

    @Test
    void newArticleWithoutPackageWordGetsKindFromAmountOnlyWhenOneFits() {
        List<DepositCheck.Item> glass = List.of(
                new DepositCheck.Item(1, false, null, new BigDecimal("20"), "PIWO JASNE 0,5L", true));
        assertThat(DepositCheck.check(glass, KINDS, new BigDecimal("20.00")).toSet()).isEqualTo(Map.of(1, (short) 92));
        // 0,50 zł mają i puszka, i PET: rodzaju nie da się ustalić z kwoty.
        DepositCheck.Result ambiguous = DepositCheck.check(glass, KINDS, new BigDecimal("10.00"));
        assertThat(ambiguous.problem()).contains("wybierz kod kaucji");
    }

    @Test
    void depositMacroSetsCodeOnArticleCard() {
        String macro = DepositMacro.build(List.of(new DepositMacro.Item("5900000000017", (short) 70)));
        assertThat(macro).contains("WEBKEY|Mercalys|txtZ4_CodeEAN_TxtBox|^a5900000000017{Enter}")
                .contains("WEBKEY|Mercalys|lstZ45_Consigne_TxtBox|^a70{Tab}")
                .contains("WEBCLICK|Mercalys|btnB6_Valider_LnkBouton")
                .endsWith("WINMIN|Mercalys ahk_exe Mercalys.exe\r\n");
    }
}
