package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import com.intermanage.backend.common.component.XlsxReader;
import com.intermanage.backend.pricecheck.component.IncidentReportParser;
import com.intermanage.backend.pricecheck.dto.ParsedIncidentReport;

/** Plik incydentów pobrany z portalu (sklep 10023, 9.12.2026), gdy leży w {@code pliki/} (poza repozytorium). */
class IncidentPortalRealFileTests {

    @Test
    void readsAllColumnsOfRealIncidentFile() throws Exception {
        Path file = find();
        Assumptions.assumeTrue(file != null, "Plik incydentów w pliki/");
        ParsedIncidentReport report = new IncidentReportParser(new XlsxReader()).parse(file);

        assertThat(report.storeNumbers()).containsExactly("10023");
        assertThat(report.items()).hasSizeGreaterThan(50);
        ParsedIncidentReport.Item petitki = report.items().stream()
                .filter(item -> item.itm8().equals("0000000541613")).findFirst().orElseThrow();
        assertThat(petitki.baseCode()).isEqualTo("095");
        assertThat(petitki.packaging()).isEqualByComparingTo("10");
        assertThat(petitki.shouldOrder()).isTrue();
        assertThat(petitki.incidentCode()).isEqualTo("033");
        assertThat(report.items()).anySatisfy(item -> {
            assertThat(item.incidentCode()).isEqualTo("001");
            assertThat(item.shouldOrder()).isNull();
        });
    }

    private static Path find() throws IOException {
        Path dir = Path.of("..", "pliki");
        if (!Files.isDirectory(dir)) {
            return null;
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(path -> path.getFileName().toString().startsWith("10023_261209_261209_W_NS_INCYDENTY"))
                    .findFirst().orElse(null);
        }
    }
}
