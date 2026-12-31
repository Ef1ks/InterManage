package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.produce.component.RegularPriceMacro;

/** Makro ceny zwykłej artykułu w promocji: taryfa sprzedaży od dziś, bez Promo i bez daty końca. */
class RegularPriceMacroTests {

    @Test
    void setsRegularPriceFromTodayWithoutPromo() {
        String macro = RegularPriceMacro.build(List.of(new RegularPriceMacro.Item("5900000000017",
                "0000011111111", new BigDecimal("4.9"), RegularPriceMacro.vatCode(new BigDecimal("5.00")))),
                LocalDate.of(2026, 12, 10));

        assertThat(macro).contains("# Ceny zwykłe artykułów w promocji: 1")
                .contains("^a5900000000017{Enter}")
                .contains("^0*11111111$")
                .contains("^a101226{Tab}")
                .contains("^a6{Tab}")
                .contains("^a4,90{Tab}")
                .contains("|^nie$")
                .endsWith("\r\n");
        assertThat(macro.lines().filter(line -> line.startsWith("WINMIN|"))).hasSize(1);
        // Nowe ceny od razu na kasy, przed schowaniem Mercalys.
        List<String> lines = macro.lines().toList();
        assertThat(lines.get(lines.size() - 2)).startsWith("WEBTILLS|Mercalys|SEND|");
    }

    /** Karta poprzedniego artykułu na starcie znika, zanim makro wpisze swój kod, a o wczytaniu świadczy nazwa. */
    @Test
    void clearsLeftCardBeforeOpeningArticle() {
        String macro = RegularPriceMacro.build(List.of(new RegularPriceMacro.Item("2482860000000", "0000099023342",
                new BigDecimal("8.99"), "6", true)), LocalDate.of(2026, 12, 29));

        assertThat(macro).containsSubsequence(
                "WEBCLICK|Mercalys|mnTv_ARTICLE_ar-e001_FicheArticle",
                "WEBIFVALUE|Mercalys|txtZ6_Libelle_TxtBox|\\S|karta-pusta|",
                "WEBCLICK|Mercalys|btnB2_RAZ_LnkBouton",
                "WEBVALUE|Mercalys|txtZ6_Libelle_TxtBox|^\\s*$|",
                "WEBKEY|Mercalys|txtZ1_CodeITM_TxtBox|^a99023342{Enter}",
                "WEBVALUE|Mercalys|txtZ6_Libelle_TxtBox|\\S|",
                "WEBCLICK|Mercalys|BanniereTarifVente_LnkAviso");
    }

    /** Data początku przeładowuje taryfę: VAT dopiero po tym, sprawdzony przed ceną i wpisany jeszcze raz, gdy zniknął. */
    @Test
    void waitsForTariffReloadBeforeVat() {
        String macro = RegularPriceMacro.build(List.of(new RegularPriceMacro.Item("2482860000000", "0000099023342",
                new BigDecimal("8.99"), "6", true)), LocalDate.of(2026, 12, 29));

        assertThat(macro).containsSubsequence(
                "WEBMARK|Mercalys|txdZ3_DateDebut_TxtBox",
                "WEBKEY|Mercalys|txdZ3_DateDebut_TxtBox|^a291226{Tab}",
                "WEBRELOAD|Mercalys|txdZ3_DateDebut_TxtBox|",
                "WEBKEY|Mercalys|lstZ5_TVA_TxtBox|^a6{Tab}",
                "WEBIFVALUE|Mercalys|lstZ5_TVA_TxtBox|^0*6$|VAT_PONOWNIE|",
                "LABEL|VAT_PONOWNIE",
                "WEBKEY|Mercalys|lstZ5_TVA_TxtBox|^a6{Tab}",
                "LABEL|VAT_WPISANY",
                "WEBVALUE|Mercalys|lstZ5_TVA_TxtBox|^0*6$",
                "WEBKEY|Mercalys|txmZ20_PdvPrixVente_TxtBox|^a8,99{Tab}");
    }

    /** 31.12.2026: Mercalys zapisał cenę bez „Utworzyć zapis ?”, a makro stało na czekaniu na to pytanie. */
    @Test
    void goesBackWhenTariffSavedWithoutQuestion() {
        String macro = RegularPriceMacro.build(List.of(new RegularPriceMacro.Item("2482860000000", "0000099002565",
                new BigDecimal("18.99"), "6", true)), LocalDate.of(2026, 12, 31));

        assertThat(macro).contains(String.join("\r\n",
                "IFDIALOG|Les Mousquetaires|Utworzy;zachowa|Oui|BEZ_PYTANIA|0",
                "WEBIFSEEN|ahk_id 1|brak|TARYFA_ZAPISANA|0",
                "LABEL|BEZ_PYTANIA",
                "WEBIFVALUE|Mercalys|txdZ3_DateDebut_TxtBox|^$|PYTANIE_POZNIEJ|3000",
                "WEBIFSEEN|ahk_id 1|brak|TARYFA_ZAPISANA|0",
                "LABEL|PYTANIE_POZNIEJ",
                "WEBWAIT|Les Mousquetaires|Oui|Utworzy;zachowa|30000",
                "WEBCLICK|Les Mousquetaires|Oui",
                "LABEL|TARYFA_ZAPISANA",
                "SLEEP|1500",
                "WEBCLICK|Mercalys|btnB1_Retour_LnkBouton"));
    }

    @Test
    void markdownSetsPromoPeriodPrintsLabelsAndSendsPricesToTills() {
        String macro = RegularPriceMacro.markdown("5900000000017", "0000011111111", new BigDecimal("3.49"),
                LocalDate.of(2026, 12, 11), LocalDate.of(2026, 12, 20), "6");

        assertThat(macro).contains("# Przecena 5900000000017")
                .contains("WEBCHECK|Mercalys|chkZ4_Promo_CheckBox1")
                .contains("txdZ11_DateFin_TxtBox|^a201226{Tab}")
                .contains("^a3,49{Tab}")
                .contains("chkZ4_Promo_CheckBox1|^tak$")
                .doesNotContain("|^nie$");
        // Nowe okno: brakujący VAT przed Promo, potem czekanie na przeładowanie i dopiero data końca.
        assertThat(macro).containsSubsequence(
                "#NEW|WEBIFVALUE|Mercalys|lstZ5_TVA_TxtBox|^0*$|VAT_WPISANY|",
                "#NEW|WEBKEY|Mercalys|lstZ5_TVA_TxtBox|^a6{Tab}",
                "LABEL|VAT_WPISANY",
                "#NEW|WEBMARK|Mercalys|chkZ4_Promo_CheckBox1",
                "\nWEBCHECK|Mercalys|chkZ4_Promo_CheckBox1",
                "#NEW|WEBRELOAD|Mercalys|chkZ4_Promo_CheckBox1|",
                "WEBWAIT|Mercalys|txdZ11_DateFin_TxtBox|",
                "txdZ11_DateFin_TxtBox|^a201226{Tab}");
        // Dawne okno: VAT-u makro nie rusza.
        assertThat(macro.lines().filter(line -> !line.startsWith("#")))
                .noneMatch(line -> line.contains("lstZ5_TVA_TxtBox"));
        List<String> lines = macro.lines().toList();
        assertThat(lines.get(lines.size() - 3)).startsWith("WEBLABELS|Mercalys|").contains("|PRINT|");
        assertThat(lines.get(lines.size() - 2)).startsWith("WEBTILLS|Mercalys|SEND|");
        assertThat(lines.getLast()).startsWith("WINMIN|");
    }

    @Test
    void mapsVatPercentToMercalysCode() {
        assertThat(RegularPriceMacro.vatCode(new BigDecimal("23"))).isEqualTo("1");
        assertThat(RegularPriceMacro.vatCode(new BigDecimal("8.00"))).isEqualTo("2");
        assertThat(RegularPriceMacro.vatCode(new BigDecimal("5"))).isEqualTo("6");
        assertThat(RegularPriceMacro.vatCode(BigDecimal.ZERO)).isNull();
        assertThat(RegularPriceMacro.vatCode(null)).isNull();
    }
}
