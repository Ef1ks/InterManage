package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.agent.component.InventoryMacro;
import com.intermanage.backend.common.component.MacroSteps;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.component.InventoryFile;

class InventoryMacroTests {

    private static final String FILE = "INVENTAIRE_20261227_215554_IMABCDEF_jan.Traite0";
    private static final String FOLDER = "N:\\AVISOCONFIG\\BACKUP";

    @Test
    void fileNameHasStationAndEanIsOnceWithSum() {
        assertThat(InventoryFile.station(InventoryFile.fileName("jan.kowalski"))).matches("IM[A-Z2-9]{6}");
        assertThat(InventoryFile.station("INVENTAIRE_20261227_215554_jan_jan.Traite0")).isNull();
        assertThat(InventoryFile.station("..\\" + FILE)).isNull();

        byte[] content = InventoryFile.content(List.of(new InventoryFile.Line("5900000000001", new BigDecimal("2.5")),
                new InventoryFile.Line("11210000094", BigDecimal.ZERO),
                new InventoryFile.Line("05900000000001", new BigDecimal("3"))));
        assertThat(new String(content, StandardCharsets.US_ASCII))
                .isEqualTo("590000000000100005500\r\n001121000009400000000\r\n");
        assertThatThrownBy(() -> InventoryFile.content(List.of(new InventoryFile.Line("5900000000001",
                new BigDecimal("60000")), new InventoryFile.Line("5900000000001", new BigDecimal("60000")))))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void macroStartsFromHistoryOnlyInTheSameInventory() {
        String macro = InventoryMacro.build(FILE, FOLDER, 48, 2);
        List<String> lines = macro.lines().toList();

        assertThat(macro).contains("|^INVENTAIRE_20261227_215554_IMABCDEF_jan\\.traite[0-9]+$|",
                "WEBIFVALUE|Mercalys|lstZ1_Numero_TxtBox|^0*48$|zamknij-przenosny|",
                "WEBKEY|Mercalys|lstZ1_Numero_TxtBox|^a48{Enter}",
                "|dgHisto|i)(?<![A-Z0-9])IMABCDEF(?![A-Z0-9])|ImgButtonTraiter_ImageButton1|brak-pliku|",
                "PDFPRINTALL|ahk_class AcrobatSDIWindow|180000|2",
                "WEBALERT|ahk_class Internet Explorer_TridentDlgFrame|Wszystkie zintegrowane|Fermer|");
        // Skok do Historii dopiero po sprawdzeniu ekranu i numeru, a droga od menu za nim.
        assertThat(at(lines, "WEBIFVALUE|Mercalys|lstZ1")).isLessThan(at(lines, "WEBGOTO|historia"));
        assertThat(at(lines, "WEBGOTO|historia")).isLessThan(at(lines, "LABEL|od-menu"));
        assertThat(at(lines, "LABEL|od-menu")).isLessThan(at(lines, "LABEL|historia"));
        // Drugi krok zaczyna się tuż przed Tak: błąd wcześniej znaczy, że pliku nie wczytano.
        assertThat(MacroSteps.count(macro)).isEqualTo(2);
        int second = at(lines, "#STEP|wczytanie pliku");
        assertThat(lines.get(second + 1)).isEqualTo("WEBCLICK|Les Mousquetaires|Oui");
        assertThat(at(lines, "WEBWAIT|Les Mousquetaires|Oui|ponownie")).isLessThan(second);
        // Każdy skok ma swoją etykietę.
        for (String line : lines) {
            assertThat(line).matches("^(#.*|[A-Z]+(\\|.*)?)$");
            if (line.startsWith("WEBGOTO|")) {
                assertThat(lines).contains("LABEL|" + line.substring("WEBGOTO|".length()));
            }
        }
        assertThat(lines).contains("LABEL|bez-historii", "LABEL|zamknij-przenosny", "LABEL|brak-inwentury",
                "LABEL|brak-pliku");
        // Pierwsze polecenie z listy odtwarzacza (patrz ProtocolMacroTests).
        assertThat(Pattern.compile("^(#[^\\n]*\\n)*SLEEP\\|").matcher(macro).find()).isTrue();
    }

    @Test
    void withoutPrintPdfIsOnlyClosedAndBadInputIsRejected() {
        assertThat(InventoryMacro.build(FILE, FOLDER, 48, 0)).doesNotContain("PDFPRINTALL")
                .contains("WINCLOSEALL|ahk_class AcrobatSDIWindow|180000");
        assertThatThrownBy(() -> InventoryMacro.build("INVENTAIRE_x.Traite0", FOLDER, 48, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> InventoryMacro.build(FILE, FOLDER, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> InventoryMacro.build(FILE, FOLDER, 48, 10))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static int at(List<String> lines, String start) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startsWith(start)) {
                return i;
            }
        }
        throw new AssertionError("Brak linii " + start);
    }
}
