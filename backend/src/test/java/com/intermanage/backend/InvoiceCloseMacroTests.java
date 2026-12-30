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

    /** Integracja zajęta przez innego użytkownika: zamknięcie komunikatu, minuta przerwy i od nowa, do 30 razy. */
    @Test
    void busyIntegrationIsRetriedEveryMinute() {
        List<String> lines = Arrays.asList(InvoiceCloseMacro
                .build(List.of(new InvoiceCloseMacro.Document("FV/1/2026", "123")), false).split("\r\n"));

        assertThat(lines.stream().filter(line -> line.startsWith("WEBOPEN|Mercalys|mnTv_ACHAT_BlFournisseursDirects|"
                + "mnTv_ACHAT_na-e014_IntegrationFichiersBl"))).hasSize(30);
        assertThat(lines.stream().filter("SLEEP|60000"::equals)).hasSize(29);
        String busy = "|ahk_class Internet Explorer_TridentDlgFrame|trakcie przetwarzania|Fermer|integracja-zajeta-1";
        assertThat(lines).contains("WEBPAGE|Les Mousquetaires|.aspx|Oui|30000" + busy,
                "WEBPAGE|Mercalys|na-e015|btnB1_Retour_LnkBouton|900000|ahk_class Internet Explorer_TridentDlgFrame|"
                        + "brak PZ|Fermer|bez-integracji" + busy);
        // Etykiety komunikatów są niżej, a po udanej integracji makro omija następne próby.
        for (int i = 0; i < lines.size(); i++) {
            String[] parts = lines.get(i).split("\\|");
            for (int label = 8; parts[0].equals("WEBPAGE") && label < parts.length; label += 4) {
                assertThat(lines.subList(i + 1, lines.size())).as(lines.get(i)).contains("LABEL|" + parts[label]);
            }
        }
        // Treść wyniku jest zapisana, zanim Powrót zamknie stronę.
        assertThat(lines.get(lines.indexOf("WEBCLICK|Mercalys|btnB1_Retour_LnkBouton") - 1))
                .isEqualTo("#WEBTEXT|Mercalys|na-e015|Wynik integracji plików");
        assertThat(lines.get(lines.indexOf("WEBCLICK|Mercalys|btnB1_Retour_LnkBouton") + 1))
                .isEqualTo("WEBGOTO|bez-integracji");
    }

    @Test
    void macroIsBuiltAgainWithTheSameInvoicesAndPrinting() {
        List<InvoiceCloseMacro.Document> documents = List.of(new InvoiceCloseMacro.Document("FV/1/2026", "123"),
                new InvoiceCloseMacro.Document("FV/2/2026", ""));
        for (boolean print : new boolean[] { true, false }) {
            String macro = InvoiceCloseMacro.build(documents, print);
            assertThat(InvoiceCloseMacro.again(macro)).isEqualTo(macro);
        }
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
