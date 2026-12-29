package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.agent.component.PortableHistory;
import com.intermanage.backend.agent.component.ProtocolMacro;
import com.intermanage.backend.dataentry.component.InvoiceCloseMacro;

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

    /** Faktury na początku makra i raporty na kilku Mercalys: wyjście jest w początku, który dostaje każde okno. */
    @Test
    void invoicesAndReportsLeaveHistoryBeforeTheirMenu() {
        String invoices = PortableHistory.leaveFirst(
                InvoiceCloseMacro.build(List.of(new InvoiceCloseMacro.Document("FV/1", "123")), true));
        assertThat(invoices).contains("WEBLIST|123|FV/1\r\n" + OPEN + "\r\nWEBIFSEEN|Mercalys|mnTp_ARTICLE|")
                .contains("LABEL|historia-zamknieta\r\nWEBENSURE|Mercalys|mnTv_ACHAT_BlFournisseursDirects|mnTp_ACHAT\r\n");

        String reports = PortableHistory.leaveFirst("#LANES|2\r\n" + OPEN + "\r\n#PART|3|Sprzedaż\r\nSLEEP|1\r\n");
        assertThat(reports.indexOf("LABEL|historia-zamknieta")).isPositive().isLessThan(reports.indexOf("#PART|"));
    }

    @Test
    void onlyTheFirstMercalysOpeningChanges() {
        String macro = OPEN + "\r\nSLEEP|1\r\n" + OPEN + "\r\n";
        assertThat(PortableHistory.leaveFirst(macro)).startsWith(OPEN + "\r\nWEBIFSEEN|").endsWith(
                "LABEL|historia-zamknieta\r\nSLEEP|1\r\n" + OPEN + "\r\n");
        assertThat(PortableHistory.leaveFirst("MARKETOPEN\r\n")).isEqualTo("MARKETOPEN\r\n");
    }
}
