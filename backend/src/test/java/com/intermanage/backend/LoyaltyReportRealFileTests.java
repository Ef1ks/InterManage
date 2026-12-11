package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.stream.Stream;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import com.intermanage.backend.common.component.XlsReader;
import com.intermanage.backend.loyalty.component.LoyaltyReportParser;
import com.intermanage.backend.loyalty.dto.ParsedLoyaltyReport;
import com.intermanage.backend.loyalty.dto.ParsedLoyaltyReport.Kind;
import com.intermanage.backend.loyalty.dto.ParsedLoyaltyReport.Line;

/** Raport wierności z portalu (sklep 10023, okres 1.01-7.12.2026), gdy leży w {@code pliki/} (poza repozytorium). */
class LoyaltyReportRealFileTests {

    @Test
    void readsRealLoyaltyReport() throws Exception {
        Path file = find();
        Assumptions.assumeTrue(file != null, "Raport wierności w pliki/");
        ParsedLoyaltyReport report = new LoyaltyReportParser(new XlsReader()).parse(Files.readAllBytes(file));

        assertThat(report.storeNumber()).isEqualTo("10023");
        assertThat(report.loyaltyFormat()).isEqualTo("super+");
        assertThat(report.periodFrom()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(report.periodTo()).isEqualTo(LocalDate.of(2026, 12, 7));
        assertThat(report.fifoUntil()).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(report.fillFrom()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(report.fillTo()).isEqualTo(LocalDate.of(2026, 12, 7));
        assertThat(report.totalMultiplier()).isEqualByComparingTo("1");

        Line delikatesy = line(report, "01");
        assertThat(delikatesy.name()).isEqualTo("Delikatesy");
        assertThat(delikatesy.department()).isEqualTo("Departament Suche");
        assertThat(delikatesy.basePurchase()).isEqualByComparingTo("3500578.49");
        assertThat(delikatesy.dddPurchase()).isEqualByComparingTo("123746.84");
        assertThat(delikatesy.fifoSales()).isEqualByComparingTo("4371530.44");
        assertThat(delikatesy.loyaltyIndex()).isBetween(new BigDecimal("0.829"), new BigDecimal("0.830"));
        // Mnożnik z komórki scalonej przy pierwszym rejonie dostaje cała grupa.
        assertThat(line(report, "02").multiplier()).isEqualByComparingTo("1");
        assertThat(line(report, "50-57,63,64").department()).isEqualTo("Departament Artykułów Przemysłowych");

        assertThat(report.lines()).filteredOn(line -> line.kind() == Kind.DEPARTMENT).extracting(Line::name)
                .containsExactly("Departament Suche", "Departament Świeże LS", "Departament Świeże Trad",
                        "Departament Artykułów Przemysłowych", "Departament Owoce Warzywa",
                        "Departament Produktów Regionalnych");
        Line produce = report.lines().stream().filter(line -> line.name().equals("Departament Owoce Warzywa"))
                .findFirst().orElseThrow();
        assertThat(produce.promoShare()).isEqualByComparingTo("0.3946");
    }

    private static Line line(ParsedLoyaltyReport report, String code) {
        return report.lines().stream().filter(line -> code.equals(line.code())).findFirst().orElseThrow();
    }

    private static Path find() throws IOException {
        Path dir = Path.of("..", "pliki");
        if (!Files.isDirectory(dir)) {
            return null;
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(path -> path.getFileName().toString().startsWith("10023_260101_261207_W_Wiernosc"))
                    .findFirst().orElse(null);
        }
    }
}
