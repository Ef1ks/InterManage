package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

import com.intermanage.backend.market.component.HourlySalesParser;
import com.intermanage.backend.market.component.PriceChangesParser;

/** Prawdziwe raporty z programu Market. Plików nie ma w repozytorium, test działa tylko tam, gdzie leżą na dysku. */
class MarketReportRealFileTests {

    private static final Path HOURS = Path.of("../pliki/m3xvplviaq.mqs.pdf");
    private static final Path CHANGES = Path.of("../pliki/m3_RaportZmianCenNaKasie_22122026_22122026.csv");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 22);

    static boolean filesExist() {
        return Files.exists(HOURS) && Files.exists(CHANGES);
    }

    @Test
    @EnabledIf("filesExist")
    void readsHourlySales() throws Exception {
        HourlySalesParser.Report report = new HourlySalesParser().parse(HOURS);
        assertThat(report.from()).isEqualTo(DAY);
        assertThat(report.to()).isEqualTo(DAY);
        assertThat(report.hours()).hasSize(16);
        assertThat(report.hours().getFirst()).isEqualTo(new HourlySalesParser.Hour(5, 1, new BigDecimal("9.43")));
        assertThat(report.hours()).contains(new HourlySalesParser.Hour(11, 199, new BigDecimal("19151.67")));
        assertThat(report.hours().stream().mapToInt(HourlySalesParser.Hour::customers).sum()).isEqualTo(2107);
        assertThat(report.hours().stream().map(HourlySalesParser.Hour::gross).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("188869.41");
    }

    @Test
    @EnabledIf("filesExist")
    void readsPriceChanges() throws Exception {
        PriceChangesParser.Report report = new PriceChangesParser().parse(Files.readAllBytes(CHANGES));
        assertThat(report.from()).isEqualTo(DAY);
        assertThat(report.rows()).hasSize(2060);
        assertThat(report.rows().stream().filter(row -> row.method().equals("ZC"))).hasSize(33);
        assertThat(report.rows().stream().filter(row -> row.method().equals("ZC")).map(PriceChangesParser.Row::value)
                .reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("-825.76");
    }
}
