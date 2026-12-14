package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.dataentry.component.InvoiceCloseMacro;

class InvoiceCloseMacroTests {

    @Test
    void blScreenIsRetriedBeforeTheMacroStops() {
        List<String> lines = Arrays.asList(InvoiceCloseMacro
                .build(List.of(new InvoiceCloseMacro.Document("FV/1/2026", "123")), false).split("\r\n"));

        assertThat(lines.stream().filter(line -> line.startsWith("WEBOPEN|Mercalys|mnTv_ACHAT_BlFournisseursDirects|"
                + "mnTv_ACHAT_ac-e082_GestionDesBl"))).hasSize(5);
        assertThat(lines).contains("WEBWAIT|Mercalys|btnB4_CreationCommande_LnkBouton||60000");
        // Każdy przeskok ma swoją etykietę niżej, a Obsługa BL jest otwarta przed kodami na bonach.
        for (int i = 0; i < lines.size(); i++) {
            String[] parts = lines.get(i).split("\\|");
            String label = parts[0].equals("WEBGOTO") ? parts[1]
                    : parts[0].equals("WEBIFSEEN") ? parts[3] : null;
            if (label != null) {
                assertThat(lines.subList(i + 1, lines.size())).as(lines.get(i)).contains("LABEL|" + label);
            }
        }
        assertThat(lines.indexOf("LABEL|bl-otwarte"))
                .isLessThan(indexStarting(lines, "WEBROWS|"));
    }

    private static int indexStarting(List<String> lines, String prefix) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startsWith(prefix)) {
                return i;
            }
        }
        return -1;
    }
}
