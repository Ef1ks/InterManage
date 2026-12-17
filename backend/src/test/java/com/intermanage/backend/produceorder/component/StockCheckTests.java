package com.intermanage.backend.produceorder.component;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.produceorder.component.StockCheck.Input;
import com.intermanage.backend.produceorder.component.StockCheck.Reason;

class StockCheckTests {

    /** 28 dni po {@code perDay}, a ostatnie {@code idle} bez sprzedaży. */
    private static double[] sales(double perDay, int idle) {
        double[] days = new double[StockCheck.SALES_DAYS];
        Arrays.fill(days, 0, days.length - idle, perDay);
        return days;
    }

    @Test
    void negativeStockIsAlwaysWrong() {
        StockCheck.Finding finding = StockCheck.check(new Input(-4, sales(2, 0), 30.0, 7, 5.0));
        assertThat(finding.reason()).isEqualTo(Reason.NEGATIVE);
        assertThat(finding.suspect()).isEqualTo(4);
        assertThat(finding.value()).isEqualTo(20);
    }

    @Test
    void regularArticleThatStoppedSellingIsProbablyGone() {
        StockCheck.Finding finding = StockCheck.check(new Input(12, sales(3, 2), null, 7, 4.0));
        assertThat(finding.reason()).isEqualTo(Reason.NOT_SELLING);
        assertThat(finding.suspect()).isEqualTo(12);
        assertThat(finding.idleDays()).isEqualTo(2);
    }

    /** Jeden dzień ciszy to przypadek, a towar sprzedawany raz na kilka dni nie musi schodzić codziennie. */
    @Test
    void shortPauseOrRareArticleIsNotSuspicious() {
        assertThat(StockCheck.check(new Input(12, sales(3, 1), null, 7, 4.0))).isNull();
        double[] rare = new double[StockCheck.SALES_DAYS];
        for (int day = 0; day < rare.length - 3; day += 4) {
            rare[day] = 1;
        }
        assertThat(StockCheck.check(new Input(5, rare, null, 7, 4.0))).isNull();
    }

    @Test
    void stockAboveDeliveriesWithinShelfLifeIsSuspicious() {
        // Przyszło 20 kg w 7 dni, na stanie 50 kg: 30 kg starszych niż trwałość.
        StockCheck.Finding finding = StockCheck.check(new Input(50, sales(4, 0), 20.0, 7, 3.0));
        assertThat(finding.reason()).isEqualTo(Reason.OLDER_THAN_DELIVERIES);
        assertThat(finding.suspect()).isEqualTo(30);
        assertThat(finding.value()).isEqualTo(90);
        // Dzień sprzedaży ponad dostawy to resztka poprzedniej dostawy, nie błąd.
        assertThat(StockCheck.check(new Input(23, sales(4, 0), 20.0, 7, 3.0))).isNull();
        // Bez dokumentów dostaw nie porównujemy.
        assertThat(StockCheck.check(new Input(50, sales(4, 0), null, 7, 3.0))).isNull();
    }

    @Test
    void smallDifferencesAreSkipped() {
        assertThat(StockCheck.check(new Input(-1, sales(2, 0), 30.0, 7, 2.0))).isNull();
        // Bez ceny nie wiadomo, czy drobne: zostaje.
        assertThat(StockCheck.check(new Input(-1, sales(2, 0), 30.0, 7, null))).isNotNull();
    }

    @Test
    void shelfDaysFromCalendarStayWithinLimits() {
        assertThat(StockCheck.shelfDays(null)).isEqualTo(7);
        assertThat(StockCheck.shelfDays(1)).isEqualTo(3);
        assertThat(StockCheck.shelfDays(10)).isEqualTo(10);
        assertThat(StockCheck.shelfDays(90)).isEqualTo(21);
    }
}
