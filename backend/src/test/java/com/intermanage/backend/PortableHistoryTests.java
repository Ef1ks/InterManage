package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.agent.component.PortableHistory;
import com.intermanage.backend.agent.component.ProtocolMacro;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;

class PortableHistoryTests {

    private static final String OPEN = "WINOPEN|Mercalys ahk_exe Mercalys.exe";

    @Test
    void openHistoryIsLeftBeforeTheFirstMenuClick() {
        String protocol = ProtocolMacro.build(ProtocolMacro.file("PROTO1_20261228_100000_IMABCDEF_jan.Traite0"),
                "N:\\AVISOCONFIG\\BACKUP", LocalDate.of(2026, 12, 28), 1);
        List<String> before = protocol.lines().toList();
        List<String> lines = PortableHistory.leaveFirst(protocol).lines().toList();

        int open = lines.indexOf(OPEN);
        int left = lines.indexOf("LABEL|historia-zamknieta");
        assertThat(lines.subList(open, left).stream().filter(line -> line.startsWith("WEBCLICK|"))).containsExactly(
                "WEBCLICK|Mercalys|mnTp_ARTICLE", "WEBCLICK|Mercalys|mnTp_ARTICLE",
                "WEBCLICK|Mercalys|mnTv_ARTICLE_ar-e001_FicheArticle",
                "WEBCLICK|Mercalys|mnTv_ARTICLE_ar-e001_FicheArticle");
        // Reszta makra bez zmian.
        assertThat(lines.subList(0, open + 1)).isEqualTo(before.subList(0, open + 1));
        assertThat(lines.subList(left + 1, lines.size())).isEqualTo(before.subList(open + 1, before.size()));
    }

    @Test
    void historyStaysAfterInventoryAndInterruptedMacrosOnly() {
        assertThat(PortableHistory.leftBy(AgentMacroKind.INVENTORY_LOAD, AgentMacroStatus.DONE)).isTrue();
        assertThat(PortableHistory.leftBy(AgentMacroKind.INVENTORY_LOAD, AgentMacroStatus.FAILED)).isTrue();
        assertThat(PortableHistory.leftBy(AgentMacroKind.PROTOCOL, AgentMacroStatus.FAILED)).isTrue();
        assertThat(PortableHistory.leftBy(AgentMacroKind.PROTOCOL, AgentMacroStatus.DONE)).isFalse();
        assertThat(PortableHistory.leftBy(AgentMacroKind.PENDING_LABELS, AgentMacroStatus.FAILED)).isFalse();
    }

    @Test
    void onlyTheFirstMercalysOpeningChanges() {
        String macro = OPEN + "\r\nSLEEP|1\r\n" + OPEN + "\r\n";
        assertThat(PortableHistory.leaveFirst(macro)).startsWith(OPEN + "\r\nWEBIFSEEN|").endsWith(
                "LABEL|historia-zamknieta\r\nSLEEP|1\r\n" + OPEN + "\r\n");
        assertThat(PortableHistory.leaveFirst("MARKETOPEN\r\n")).isEqualTo("MARKETOPEN\r\n");
    }
}
