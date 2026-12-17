package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.basedelivery.component.MeaCodeMacro;

/** Które kody makro MEA wpisało: z podsumowania odtwarzacza i kroków skończonych przed błędem. */
class MeaCodeMacroTests {

    @Test
    void codesComeFromStepsOfMacro() {
        assertThat(MeaCodeMacro.codes(MeaCodeMacro.build(List.of("52817", "60001")))).containsExactly("52817", "60001");
    }

    /** 17.12.2026: 30 s na ekran i 2 min na integrację to było za mało, gdy Mercalys wolno pracował. */
    @Test
    void waitsLongEnoughForSlowMercalys() {
        assertThat(MeaCodeMacro.build(List.of("52817")).lines().filter(line -> line.startsWith("WEBWAIT|")))
                .isNotEmpty().allMatch(line -> Integer.parseInt(line.substring(line.lastIndexOf('|') + 1)) >= 300_000);
    }

    @Test
    void doneMacroEntersCodesWithFilesOrWithoutSummaryLine() {
        String message = "52817: obsłużone pliki: 2 (0 wierszy)\n60001: obsłużone pliki: 0";
        assertThat(MeaCodeMacro.entered(List.of("52817", "60001", "70002"), true, null, message))
                .containsExactly("52817", "70002");
    }

    @Test
    void failedMacroEntersOnlyFinishedStepsAndCodesWithFiles() {
        assertThat(MeaCodeMacro.entered(List.of("52817", "60001", "70002"), false, 1,
                "Zatrzymane na kroku 2 z 3: kod MEA 60001.\nBrak okna")).containsExactly("52817");
        assertThat(MeaCodeMacro.entered(List.of("52817", "60001"), false, null, "60001: obsłużone pliki: 1\nBłąd"))
                .containsExactly("60001");
        assertThat(MeaCodeMacro.entered(List.of("52817"), false, null, null)).isEmpty();
    }
}
