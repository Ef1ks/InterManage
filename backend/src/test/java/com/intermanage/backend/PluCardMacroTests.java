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
                .contains("WEBKEY|Mercalys|txtZ1_Commentaire1_TxtBox|^aKOD: %PLU%\r\n")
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
        assertThat(other).doesNotContain("WEBSET").doesNotContain("txtZ10_DateLimiteConso_TxtBox");
    }
}
