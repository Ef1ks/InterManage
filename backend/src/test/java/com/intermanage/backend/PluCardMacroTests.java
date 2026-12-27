package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.plucard.component.PluCardMacro;
import com.intermanage.backend.plucard.component.PluText;

/** Teksty na Kartę PLU (bez polskich liter, enterów i kreski makra) i makro Karty PLU. */
class PluCardMacroTests {

    @Test
    void textIsAsciiOneLineAndCutAtWord() {
        assertThat(PluText.clean("Skład: śledź 45%,\nmajonez (olej  rzepakowy | żółtko)\r\n", 500))
                .isEqualTo("Sklad: sledz 45%, majonez (olej rzepakowy zoltko)");
        assertThat(PluText.clean("Przechowywać w temp. od 0°C do 6 °C", 100))
                .isEqualTo("Przechowywac w temp. od 0 st. C do 6 st. C");
        assertThat(PluText.clean("ZAKŁAD MIĘSNY «Łąka» Sp. z o.o.", 100)).isEqualTo("ZAKLAD MIESNY Laka Sp. z o.o.");
        assertThat(PluText.clean("   \n ", 100)).isNull();
        assertThat(PluText.clean(null, 100)).isNull();
        String cut = PluText.clean("mleko, sól, " + "kultury bakterii, ".repeat(10), 40);
        assertThat(cut).hasSizeLessThanOrEqualTo(40).isEqualTo("mleko, sol, kultury bakterii, kultury");
    }

    @Test
    void compositionHasNutritionInOneLineAfterIngredients() {
        String nutrition = "Wartość odżywcza w 100 g:\nenergia 1046 kJ/250 kcal\ntłuszcz 18 g, białko 21 g, sól 2,2 g";
        assertThat(PluText.composition("wieprzowina 80%,\nsól", nutrition)).isEqualTo(
                "wieprzowina 80%, sol. Wartosc odzywcza w 100 g: energia 1046 kJ/250 kcal tluszcz 18 g, bialko 21 g,"
                        + " sol 2,2 g");
        assertThat(PluText.composition("mleko", null)).isEqualTo("mleko");
        assertThat(PluText.composition(null, "białko 21 g")).isEqualTo("bialko 21 g");
        assertThat(PluText.composition(null, null)).isNull();
        // Skład ma pierwszeństwo, wartości odżywcze ucinane po całej pozycji, sam nagłówek odpada.
        String ingredients = "mleko, " + "kultury bakterii, ".repeat(25) + "sol";
        String cut = PluText.composition(ingredients, "Wartosc odzywcza w 100 g: tluszcz 18 g, bialko 21 g, sol 2 g");
        assertThat(cut).hasSizeLessThanOrEqualTo(PluText.COMPOSITION_LENGTH)
                .startsWith(ingredients + ". Wartosc odzywcza w 100 g: tluszcz 18 g").doesNotEndWith(",")
                .doesNotContain("bialko");
        assertThat(PluText.composition("x ".repeat(240) + "y", "Wartosc odzywcza w 100 g: tluszcz 18 g, bialko 21 g"))
                .doesNotContain("Wartosc");
    }

    @Test
    void severalCardsEndWithOneSendToTillsAndReportEachPlu() {
        String macro = PluCardMacro.buildAll(java.util.List.of(
                new PluCardMacro.Card("2405760000000", "SALATKA", null, null, null, null, "1", "83"),
                new PluCardMacro.Card("2405770000000", "SZYNKA", "mieso", null, null, 10, "1", "83")));
        assertThat(macro.lines().filter(line -> line.startsWith("#STEP|")).toList())
                .containsExactly("#STEP|kod PLU 2405760000000", "#STEP|kod PLU 2405770000000");
        assertThat(macro.split("WINOPEN\\|", -1)).hasSize(2);
        assertThat(macro).contains("|wpis-2|0|Kod PLU 2405770000000: %PLU%\r\nLABEL|wpis-2\r\n#ENDSTEPS\r\nWEBLABELS|");
        assertThat(macro.split("WEBTILLS\\|", -1)).hasSize(2);
        assertThat(PluCardMacro.outcomes("Kod PLU 2405760000000: 0137\r\nKod PLU 2405770000000: \r\ninne"))
                .containsEntry("2405760000000", "137").containsEntry("2405770000000", "").hasSize(2);
    }

    @Test
    void macroFillsPluCardAndCreatesMissingPlu() {
        String macro = PluCardMacro.build(new PluCardMacro.Card("2405760000000", "SALATKA SLEDZIOWA BIALA",
                "sledz 45%, majonez", "Zaklad | Testowy", null, 10, "1", "83"));
        assertThat(macro)
                .startsWith("# Karta PLU: SALATKA SLEDZIOWA BIALA (2405760000000)\r\nWINOPEN|Mercalys ahk_exe Mercalys.exe\r\n")
                .contains("WEBKEY|Mercalys|txtZ4_CodeEAN_TxtBox|^a2405760000000{Enter}\r\n")
                .contains("WEBIFVALUE|Mercalys|lstZ28_Unite_TxtBox|^(?!\\s*0*2\\s*$)|jednostka-kg|500\r\n")
                .contains("WEBDBLROW|Mercalys|dgDetail|2405760000000|30000\r\n")
                .contains("WEBREAD|Mercalys|txtZ12_CodePLU_TxtBox|PLU|^(\\d{1,4})?$|30000|1\r\n")
                .contains("WEBREAD|Mercalys|txeZ14_ToucheBalance_TxtBox|PLU|^[1-9]\\d{0,3}$|15000|1\r\n")
                .contains("WEBIFVALUE|Mercalys|txtZ12_CodePLU_TxtBox|^0?$|ma-plu|500\r\n")
                .contains("WEBKEY|Mercalys|lstZ11_SectionPLUCode_TxtBox|^a1{Tab}\r\n")
                .contains("WEBKEY|Mercalys|lstZ16_TypePLU_TxtBox|^a2{Tab}\r\n")
                .contains("WEBCLICK|Mercalys|btnB6_FichePLU_LnkBouton\r\n")
                .contains("WEBSET|Mercalys|txtZ15_Composition_TxtBox|sledz 45%, majonez|30000\r\n")
                .contains("WEBSET|Mercalys|txtZ16_Fabricant_TxtBox|Zaklad   Testowy|30000\r\n")
                .doesNotContain("txtZ17_MsgConservation_TxtBox")
                .contains("WEBKEY|Mercalys|txtZ10_DateLimiteConso_TxtBox|^a10\r\n")
                .contains("WEBSET|Mercalys|txtZ1_Commentaire1_TxtBox|KOD: %PLU%|30000\r\n")
                .contains("WEBKEY|Mercalys|lstZ37_FormatEtiq_TxtBox|^a83{Tab}\r\n")
                .contains("WEBWAIT|Les Mousquetaires|Oui|zachowa|30000\r\n")
                .endsWith("WEBCLICK|Mercalys|btnB2_RAZ_LnkBouton\r\nWEBVALUE|Mercalys|txtZ4_CodeEAN_TxtBox|^$|30000\r\n"
                        + "WINMIN|Mercalys ahk_exe Mercalys.exe\r\n");
        // Obie gałęzie (nowy kod PLU i już nadany) wpisują Kartę PLU; WEBGOTO skacze tylko w dół.
        assertThat(macro.split("btnB6_FichePLU_LnkBouton", -1)).hasSize(3);
        assertThat(macro.indexOf("WEBGOTO|koniec")).isLessThan(macro.indexOf("LABEL|ma-plu"));
        assertThat(macro.indexOf("LABEL|ma-plu")).isLessThan(macro.indexOf("LABEL|koniec"));

        String other = PluCardMacro.build(new PluCardMacro.Card("2400001000005", "SALATKA", null, null, null, null,
                "1", "83"));
        assertThat(other).doesNotContain("WEBSET|Mercalys|txtZ15").doesNotContain("WEBSET|Mercalys|txtZ16").doesNotContain("txtZ10_DateLimiteConso_TxtBox");
    }

    @Test
    void additionalScaleCodeOpensCardByItm8() {
        String macro = PluCardMacro.build(new PluCardMacro.Card("2400010000000", "TWAROG", null, null, null, null, "1",
                "83", "5903154000078", "0000099006878"));
        assertThat(macro).contains("WEBKEY|Mercalys|txtZ1_CodeITM_TxtBox|^a99006878{Enter}\r\nWEBVALUE|Mercalys|txtZ4_CodeEAN_TxtBox|^0*[1-9]\\d*$|30000\r\n")
                .contains("WEBVALUE|Mercalys|txtZ1_CodeITM_TxtBox|^0*99006878$")
                .contains("WEBDBLROW|Mercalys|dgDetail|2400010000000|30000\r\n")
                .doesNotContain("WEBVALUE|Mercalys|txtZ4_CodeEAN_TxtBox|^2400010000000$");
    }

    @Test
    void textsOnlyChangesPluCardWithoutUnitTypeOrNewCode() {
        String macro = PluCardMacro.build(new PluCardMacro.Card("2405770000000", "PIEROGI", null, "Nowy producent",
                null, 7, "1", "83", null, null, false, true));
        assertThat(macro).contains("WEBREAD|Mercalys|txtZ12_CodePLU_TxtBox|PLU|^(\\d{1,4})?$|30000|1",
                "WEBVALUE|Mercalys|txtZ12_CodePLU_TxtBox|^0*[1-9]\\d{0,3}$",
                "WEBSET|Mercalys|txtZ16_Fabricant_TxtBox|Nowy producent|",
                "WEBKEY|Mercalys|txtZ10_DateLimiteConso_TxtBox|^a7")
                .doesNotContain("lstZ28_Unite", "lstZ05_Unite", "lstZ16_TypePLU", "lstZ11_SectionPLUCode",
                        "lnkZ42_TexteLibre", "lstZ37_FormatEtiq", "btnB4_Valider", "WEBSET|Mercalys|txtZ15_Composition",
                        "WEBSET|Mercalys|txtZ17_MsgConservation");
        // Bez kodu PLU na wierszu makro staje, zanim otworzy Kartę PLU.
        assertThat(macro.indexOf("WEBVALUE|Mercalys|txtZ12_CodePLU_TxtBox|^0*[1-9]"))
                .isLessThan(macro.indexOf("WEBCLICK|Mercalys|btnB6_FichePLU_LnkBouton"));
    }

    @Test
    void replacingDeletesOldPluAndCopiesItsCard() {
        String macro = PluCardMacro.build(new PluCardMacro.Card("2400010000000", "SERNIK", null, "Nowy producent", null,
                null, "2", "", null, null, true));
        int read = macro.indexOf("WEBREAD|Mercalys|txtZ15_Composition_TxtBox|SKLAD|");
        int delete = macro.indexOf("WEBCLICK|Mercalys|btnB7_SupprimerPLU_LnkBouton\r\n"
                + "WEBWAIT|Les Mousquetaires|Oui|Usuni|30000\r\nWEBCLICK|Les Mousquetaires|Oui\r\n");
        int section = macro.indexOf("WEBKEY|Mercalys|lstZ11_SectionPLUCode_TxtBox|^a2{Tab}");
        int copied = macro.indexOf("WEBSET|Mercalys|txtZ15_Composition_TxtBox|%SKLAD%|");
        assertThat(read).isPositive().isLessThan(delete);
        assertThat(delete).isLessThan(section);
        assertThat(section).isLessThan(copied);
        assertThat(copied).isLessThan(macro.indexOf("WEBGOTO|koniec"));
        assertThat(macro.indexOf("WEBGOTO|koniec")).isLessThan(macro.indexOf("LABEL|bez-starego-plu"));
        // Nowy tekst ma pierwszeństwo, a bez starego kodu nie ma czego przenosić.
        assertThat(macro).contains("txtZ16_Fabricant_TxtBox|Nowy producent|").doesNotContain("%PRODUCENT%");
        assertThat(macro.split("%SKLAD%", -1)).hasSize(2);
        // Nieznany format etykiety zostaje z karty.
        assertThat(macro).doesNotContain("WEBKEY|Mercalys|lstZ37_FormatEtiq_TxtBox");
    }
}
