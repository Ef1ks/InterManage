package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.agent.component.PendingLabelsMacro;

class PendingLabelsMacroTests {

    @Test
    void addsRealSubfamiliesAsRanges() {
        String macro = PendingLabelsMacro.build();
        assertThat(PendingLabelsMacro.hasLabels(macro)).isTrue();
        // Dziury w numerach i granica rodziny kończą zakres, rejony i rodziny są pomijane.
        assertThat(PendingLabelsMacro.withNomenclature(macro, List.of("01", "0112", "011201", "011202", "011204",
                "011205", "012101", "999999", "990101", "010199", "010200")))
                .isEqualTo(macro + "#NOMENKLATURA|010199,010200,011201-02,011204-05,012101,990101,999999\r\n");
        assertThat(PendingLabelsMacro.withNomenclature(macro, List.of())).isEqualTo(macro);
    }
}
