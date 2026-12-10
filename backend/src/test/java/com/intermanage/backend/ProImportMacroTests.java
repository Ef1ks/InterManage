package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.promotion.component.ProImportMacro;

/** Ceny promocji z plików .PRO składane przez serwer: daty operacji, krok na plik i osobne etykiety plików. */
class ProImportMacroTests {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 9);

    @Test
    void eachFileIsStepWithOwnLabelsAndEndDateAfterPause() {
        String macro = ProImportMacro.build(List.of(
                new ProImportMacro.File("482101", "3-12", LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 12),
                        "N:\\ALOA\\PRO\\IMPORT\\3-12.PRO"),
                new ProImportMacro.File("482102", "10-23", LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 23),
                        "N:\\ALOA\\PRO\\IMPORT\\10-23.PRO")), TODAY);
        List<String> lines = macro.lines().toList();

        assertThat(MacroSteps.count(macro)).isEqualTo(2);
        // Początek przed dziś = dziś; między początkiem a końcem przerwa (sklep 10023: 21226 zamiast 121226).
        int start = lines.indexOf("WEBKEY|Mercalys|txdZ6_DebutOp_TxtBox|^a091226{Tab}");
        assertThat(start).isPositive();
        assertThat(lines.get(start + 1)).isEqualTo("SLEEP|1000");
        assertThat(lines.get(start + 2)).isEqualTo("WEBKEY|Mercalys|txdZ7_FinOp_TxtBox|^a121226{Tab}");
        assertThat(lines).contains("WEBVALUE|Mercalys|txdZ7_FinOp_TxtBox|^12/?12/?(20)?26$",
                "WEBKEY|Mercalys|txdZ6_DebutOp_TxtBox|^a101226{Tab}",
                "FILEOPEN|N:\\ALOA\\PRO\\IMPORT\\3-12.PRO|30000",
                "FILEOPEN|N:\\ALOA\\PRO\\IMPORT\\10-23.PRO|30000",
                "LABEL|KOD_WOLNY_1", "LABEL|KOD_WOLNY_2", "LABEL|DATY_OK_1", "LABEL|DATY_OK_2");
        // Etykiety skoków nie powtarzają się (odtwarzacz skacze do pierwszej w dół).
        List<String> labels = lines.stream().filter(line -> line.startsWith("LABEL|")).toList();
        assertThat(labels).doesNotHaveDuplicates();
        assertThat(lines.getLast()).isEqualTo("WINMIN|Mercalys ahk_exe Mercalys.exe");
    }

    @Test
    void sameStartDateErrorIsFixedBeforeNegativeMargin() {
        String macro = ProImportMacro.build(List.of(new ProImportMacro.File("482101", "3-12", LocalDate.of(2026, 12, 10),
                LocalDate.of(2026, 12, 12), "N:\\ALOA\\PRO\\IMPORT\\3-12.PRO")), TODAY);
        List<String> lines = macro.lines().toList();

        int sameStart = lines.indexOf("WEBIFDBLROW|Mercalys|*|identyczn|PRO_MARGIN_1_1|3000");
        int margin = lines.indexOf("WEBIFDBLROW|Mercalys|*|ujemn|PRO_FIXED_1|3000");
        assertThat(sameStart).isPositive().isLessThan(margin);
        assertThat(lines.subList(sameStart, margin)).contains(
                "WEBTEXTCLICK|Mercalys|Zastosować nową promo dla wszystkich artykułów będących już w innej promo z tą samą datą początku|30000",
                "WEBIFSEEN|Les Mousquetaires|Oui|PRO_SAME_OK_1_1|5000", "LABEL|PRO_MARGIN_1_1");
        assertThat(lines.stream().filter(line -> line.startsWith("LABEL|")).toList()).doesNotHaveDuplicates();
    }
}
