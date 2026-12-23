package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.agent.component.ProductFileMacro;
import com.intermanage.backend.agent.component.SupplierOriginMacro;
import com.intermanage.backend.common.component.MacroSteps;

class ProductFileMacroTests {

    @Test
    void slowScreenIsWaitedForAndRetried() {
        List<String> lines = ProductFileMacro.build(List.of(
                new ProductFileMacro.File("H:\\CAD\\CADBEZP-A.xls", "538", List.of("5900344046236;5")),
                new ProductFileMacro.File("H:\\CAD\\CADBEZP-B.xls", "152", List.of("5900344046243;8")))).lines().toList();

        // Na każdy plik: 3 próby po 45 s i ostatnia z dłuższym czekaniem.
        assertThat(lines.stream().filter(
                "WEBOPEN|Mercalys|mnTv_CADENCIER_CadencierDirect|mnTv_CADENCIER_ca-e013_TousLesArticles"::equals))
                .hasSize(8);
        assertThat(lines).contains(
                "WEBIFSEEN|Mercalys|btnB4_Sel_LnkBouton|artykuly-1-proba-2|45000",
                "WEBWAIT|Mercalys|btnB4_Sel_LnkBouton||120000",
                "WEBWAIT|Mercalys|lstZ4_Fournisseur_TxtBox||120000",
                "WEBWAIT|Mercalys|btnB2_Integrer_LnkBouton||120000",
                // Integracja trwa nawet 30 min.
                "PDFCLOSE|2700000");
        // Każdy przeskok ma swoją etykietę niżej w tym samym kroku.
        for (int i = 0; i < lines.size(); i++) {
            String[] parts = lines.get(i).split("\\|");
            String label = parts[0].equals("WEBGOTO") ? parts[1] : parts[0].equals("WEBIFSEEN") ? parts[3]
                    : parts[0].equals("WEBIFVALUE") ? parts[4] : null;
            if (label != null) {
                List<String> below = lines.subList(i + 1, lines.size());
                List<String> step = below.stream()
                        .takeWhile(line -> !line.startsWith("#STEP|") && !line.equals("#ENDSTEPS")).toList();
                assertThat(step).as(lines.get(i)).contains("LABEL|" + label);
            }
        }
    }

    /** Pytanie „Bieżące cadencier nie jest puste!” zasłania ekran Instalacja: „Tak” idzie, zanim makro czeka na ekran. */
    @Test
    void notEmptyCadencierIsConfirmedBeforeWaitingForScreen() {
        List<String> lines = ProductFileMacro.build(List.of(
                new ProductFileMacro.File("H:\\CAD\\CADBEZP-A.xls", "152", List.of()))).lines().toList();
        String open = "WEBOPEN|Mercalys|mnTv_CADENCIER_CadencierDirect|mnTv_CADENCIER_ca-e010_InstallationDirect";

        assertThat(lines.stream().filter(open::equals)).hasSize(4);
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).equals(open)) {
                assertThat(lines.get(i + 1)).isEqualTo("WEBDIALOG|Les Mousquetaires|nie jest puste|Oui|3000");
                assertThat(lines.get(i + 2)).startsWith("WEBIFSEEN|Mercalys|lstZ4_Fournisseur_TxtBox|instalacja-1-");
            }
        }
    }

    /** Dostawcy bazy na Pochodz. 2 przed pierwszym plikiem i z powrotem na 1 po ostatnim, także po wznowieniu. */
    @Test
    void baseSuppliersChangeOriginAroundFiles() {
        String macro = ProductFileMacro.build(List.of(
                new ProductFileMacro.File("H:\\CAD\\CADBEZP-A.xls", "00538", List.of()),
                new ProductFileMacro.File("H:\\CAD\\CADBEZP-B.xls", "88110", List.of())));
        assertThat(SupplierOriginMacro.changed(macro)).containsExactly("538", "88110");
        for (String text : List.of(macro, MacroSteps.remaining(macro, 1))) {
            assertThat(text.lines().filter(line -> line.startsWith("WEBKEY|Mercalys|lstZ02_Origine_TxtBox|")
                    || line.startsWith("FILEOPEN|H:\\CAD\\CADBEZP-B.xls")).map(line -> line.replaceAll("\\|\\d+$", "")))
                    .containsExactly("WEBKEY|Mercalys|lstZ02_Origine_TxtBox|^a2{Tab}",
                            "WEBKEY|Mercalys|lstZ02_Origine_TxtBox|^a2{Tab}", "FILEOPEN|H:\\CAD\\CADBEZP-B.xls",
                            "WEBKEY|Mercalys|lstZ02_Origine_TxtBox|^a1{Tab}",
                            "WEBKEY|Mercalys|lstZ02_Origine_TxtBox|^a1{Tab}");
        }
        assertThat(SupplierOriginMacro.changed(ProductFileMacro.build(List.of(
                new ProductFileMacro.File("H:\\CAD\\CADBEZP-C.xls", "152", List.of()))))).isEmpty();
        assertThat(SupplierOriginMacro.changed(SupplierOriginMacro.restore(List.of("538")))).isEmpty();
    }
}
