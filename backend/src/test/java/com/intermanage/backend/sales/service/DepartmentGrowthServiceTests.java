package com.intermanage.backend.sales.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.sales.dto.DepartmentGrowthReport.CauseKind;
import com.intermanage.backend.sales.service.DepartmentGrowthService.Gaps;
import com.intermanage.backend.sales.service.DepartmentGrowthService.Periods;
import com.intermanage.backend.sales.service.DepartmentGrowthService.Sold;
import com.intermanage.backend.sales.service.DepartmentGrowthService.Sum;

/** Podział różnicy artykułu na przyczyny (zawsze sumuje się do różnicy), braki towaru i przesunięte święta. */
class DepartmentGrowthServiceTests {

    private static final BigDecimal STORE_GROWS_30 = new BigDecimal("1.3");

    @Test
    void splitsDifferenceIntoPromotionPriceAndDemand() {
        // Rok temu 100 szt. po 10 zł bez promocji; teraz 60 szt. po 12 zł i 80 szt. w promocji po 8 zł.
        Sold sold = sold(sum(100, 1000), sum(140, 1360), Sum.ZERO, sum(80, 640));
        Map<CauseKind, BigDecimal> parts = DepartmentGrowthService.split(sold, STORE_GROWS_30, Gaps.NONE);
        assertThat(parts.get(CauseKind.PROMOTION)).isEqualByComparingTo("640");
        assertThat(parts.get(CauseKind.PRICE)).isEqualByComparingTo("120");
        assertThat(parts.get(CauseKind.DEMAND)).isEqualByComparingTo("-700");
        assertThat(total(parts)).isEqualByComparingTo(sold.excess(STORE_GROWS_30)).isEqualByComparingTo("60");
    }

    @Test
    void newAndLostArticlesAreWholeCause() {
        assertThat(DepartmentGrowthService.split(sold(Sum.ZERO, sum(10, 200), Sum.ZERO, sum(5, 90)), STORE_GROWS_30,
                Gaps.NONE)).containsOnlyKeys(CauseKind.NEW_ARTICLES)
                .extractingByKey(CauseKind.NEW_ARTICLES).isEqualTo(new BigDecimal("200.0"));
        assertThat(DepartmentGrowthService.split(sold(sum(10, 200), Sum.ZERO, Sum.ZERO, Sum.ZERO), STORE_GROWS_30,
                Gaps.NONE)).containsOnlyKeys(CauseKind.LOST_ARTICLES)
                .extractingByKey(CauseKind.LOST_ARTICLES).isEqualTo(new BigDecimal("-260.0"));
    }

    @Test
    void lowerQuantityWithSaleGapIsMissingStock() {
        Sold fell = sold(sum(100, 1000), sum(60, 600), Sum.ZERO, Sum.ZERO);
        assertThat(DepartmentGrowthService.split(fell, BigDecimal.ONE, new Gaps(null, 10)))
                .containsKey(CauseKind.STOCK_GAPS).doesNotContainKey(CauseKind.DEMAND);
        // Przerwa rok temu nie tłumaczy spadku teraz.
        assertThat(DepartmentGrowthService.split(fell, BigDecimal.ONE, new Gaps(10, null)))
                .containsKey(CauseKind.DEMAND).doesNotContainKey(CauseKind.STOCK_GAPS);
    }

    @Test
    void gapCountsOnlyForArticlesSellingRegularly() {
        assertThat(DepartmentGrowthService.gap(18, 10, 28)).isEqualTo(10);
        assertThat(DepartmentGrowthService.gap(26, 2, 28)).isNull();
        // Schodzi raz na kilka dni: 10 dni bez sprzedaży to nie brak towaru.
        assertThat(DepartmentGrowthService.gap(5, 10, 28)).isNull();
        assertThat(DepartmentGrowthService.gap(1, 0, 1)).isNull();
    }

    @Test
    void calendarShowsMovedEaster() {
        // Wielkanoc 5.04.2026 i 20.04.2025: marzec z przygotowaniami tylko w 2026.
        assertThat(DepartmentGrowthService.calendar(new Periods(LocalDate.of(2025, 3, 3), LocalDate.of(2025, 3, 30),
                LocalDate.of(2026, 3, 2), LocalDate.of(2026, 3, 29))))
                .anyMatch(line -> line.startsWith("Wielkanoc 5.04.2026"));
        assertThat(DepartmentGrowthService.calendar(new Periods(LocalDate.of(2025, 10, 6), LocalDate.of(2025, 10, 12),
                LocalDate.of(2026, 10, 5), LocalDate.of(2026, 10, 11)))).isEmpty();
    }

    private static BigDecimal total(Map<CauseKind, BigDecimal> parts) {
        return parts.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static Sum sum(int quantity, int gross) {
        return new Sum(BigDecimal.valueOf(quantity), BigDecimal.valueOf(gross));
    }

    private static Sold sold(Sum before, Sum now, Sum promotionBefore, Sum promotionNow) {
        return new Sold("0000000000501", "050101", "KAWA", null, null, before, now, promotionBefore, promotionNow);
    }
}
