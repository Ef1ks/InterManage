package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.agent.component.ProductFileMacro;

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
            String label = parts[0].equals("WEBGOTO") ? parts[1] : parts[0].equals("WEBIFSEEN") ? parts[3] : null;
            if (label != null) {
                List<String> below = lines.subList(i + 1, lines.size());
                List<String> step = below.stream()
                        .takeWhile(line -> !line.startsWith("#STEP|") && !line.equals("#ENDSTEPS")).toList();
                assertThat(step).as(lines.get(i)).contains("LABEL|" + label);
            }
        }
    }
}
