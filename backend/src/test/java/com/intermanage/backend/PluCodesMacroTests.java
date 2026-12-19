package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.plucard.component.PluCodesMacro;

/** Kody PLU z Wprowadzania danych składane przez serwer: krok na EAN, kaucja, termin spożycia i „KOD:” wprost. */
class PluCodesMacroTests {

    @Test
    void eachEanIsStepWithCommentSetDirectly() {
        String macro = PluCodesMacro.build(List.of(new PluCodesMacro.Item("2400001000005", null),
                new PluCodesMacro.Item("2400002000004", (short) 70)), new PluCodesMacro.Settings("1", "83", "2", 10, false));
        List<String> lines = macro.lines().toList();

        assertThat(MacroSteps.count(macro)).isEqualTo(2);
        assertThat(lines).contains("WEBSET|Mercalys|txtZ1_Commentaire1_TxtBox|KOD: %PLU%|30000",
                "WEBVALUE|Mercalys|txtZ1_Commentaire1_TxtBox|^KOD: %PLU%$",
                "WEBKEY|Mercalys|lstZ45_Consigne_TxtBox|^a70{Tab}",
                "WEBKEY|Mercalys|txtZ10_DateLimiteConso_TxtBox|^a10",
                "WEBKEY|Mercalys|lstZ11_SectionPLUCode_TxtBox|^a1{Tab}",
                "WEBKEY|Mercalys|lstZ37_FormatEtiq_TxtBox|^a83{Tab}");
        assertThat(macro).doesNotContain("^aKOD:");
        assertThat(lines.stream().filter(line -> line.startsWith("LABEL|")).toList()).doesNotHaveDuplicates();
        // Wznowienie od drugiego EAN-u: początek (Karta Artykułu) zostaje, pierwszego EAN-u już nie ma.
        String resumed = MacroSteps.remaining(macro, 1);
        assertThat(resumed).contains("mnTv_ARTICLE_ar-e001_FicheArticle", "2400002000004")
                .doesNotContain("2400001000005");
    }

    /** Wyrób na sztuki: typ PLU 1, a jednostki karty i kodu zostają, jak wczytał je plik. */
    @Test
    void pieceArticleKeepsItsUnit() {
        String macro = PluCodesMacro.build(List.of(new PluCodesMacro.Item("2400001000005", null)),
                new PluCodesMacro.Settings("1", "83", "1", null, true));

        assertThat(macro).contains("WEBKEY|Mercalys|lstZ16_TypePLU_TxtBox|^a1{Tab}")
                .doesNotContain("lstZ28_Unite_TxtBox", "lstZ05_Unite_TxtBox");
    }
}
