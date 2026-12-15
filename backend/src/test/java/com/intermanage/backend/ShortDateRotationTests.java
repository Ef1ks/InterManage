package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.sales.component.FamilyGrowth;
import com.intermanage.backend.sales.component.InStockSales.History;
import com.intermanage.backend.sales.component.InStockSales.Period;
import com.intermanage.backend.sales.component.InStockSales.Result;
import com.intermanage.backend.sales.component.ShortDateRotation;
import com.intermanage.backend.sales.component.ShortDateRotation.Manual;

/** Krótki termin: nagła rotacja wobec rodziny i samego artykułu, wyjście dopiero po kolejnej dostawie. */
class ShortDateRotationTests {

    private static final double FAMILY = 10;

    private final LocalDate day = LocalDate.of(2026, 10, 1);
    private final LocalDate last = day.plusDays(60);

    @Test
    void articleSellingMuchFasterThanFamilyIsShortDate() {
        assertThat(check(null, period(0, 7, 50))).isTrue();
        assertThat(check(null, period(0, 7, 30))).isFalse();
        assertThat(ShortDateRotation.isShortDate(history(null, period(0, 7, 50)), null, p -> 1, null, last))
                .isFalse();
    }

    @Test
    void steadyBestsellerIsNot() {
        // Przed pierwszą dostawą sprzedawał się tak samo.
        assertThat(ShortDateRotation.isShortDate(
                history(new Result(70, new BigDecimal("480")), period(0, 7, 50)), FAMILY, p -> 1, null, last))
                .isFalse();
        // Bez wcześniejszej sprzedaży: ponad 30 dni takiej rotacji to zwykła sprzedaż, także po kolejnych dostawach.
        assertThat(check(null, period(0, 7, 50), period(7, 7, 50), period(14, 7, 50), period(21, 7, 50),
                period(28, 7, 50), period(35, 7, 50))).isFalse();
    }

    @Test
    void promotionFromBaseIsNot() {
        assertThat(check(null, new Period(day, 7, new BigDecimal("50"), false))).isFalse();
    }

    @Test
    void leavesOnlyAfterDeliveryWithDifferentRotation() {
        assertThat(check(null, period(0, 7, 50), period(20, 7, 45))).isTrue();
        assertThat(check(null, period(0, 7, 50), period(20, 7, 12))).isFalse();
        // Zwykła dostawa, a po niej znów nagła sprzedaż.
        assertThat(check(null, period(0, 7, 50), period(20, 7, 12), period(40, 7, 60))).isTrue();
        // Dostawa z wczoraj jeszcze nic nie mówi.
        assertThat(ShortDateRotation.isShortDate(history(null, period(0, 7, 50), period(20, 1, 1)),
                FAMILY, p -> 1, null, day.plusDays(21))).isTrue();
    }

    @Test
    void manualMoveHoldsUntilNextDelivery() {
        Manual out = new Manual(false, day.plusDays(10));
        assertThat(check(out, period(0, 7, 50))).isFalse();
        // Uznany za zwykły artykuł: taka sama rotacja po kolejnej dostawie nie jest już nagła, dużo wyższa tak.
        assertThat(check(out, period(0, 7, 50), period(20, 7, 50))).isFalse();
        assertThat(check(out, period(0, 7, 50), period(20, 7, 200))).isTrue();

        Manual in = new Manual(true, day.plusDays(10));
        assertThat(check(in, period(0, 7, 20))).isTrue();
        assertThat(check(in, period(0, 7, 20), period(20, 7, 18))).isTrue();
        assertThat(check(in, period(0, 7, 20), period(20, 7, 5))).isFalse();
        assertThat(ShortDateRotation.isShortDate(null, null, p -> 1, in, last)).isTrue();
    }

    @Test
    void growthOfWholeFamilyScalesRotation() {
        // Rodzina sprzedaje 10 dziennie, a w tygodniu od 40. dnia 20: rotacja 50 to wtedy tyle co zwykle 25.
        TreeMap<LocalDate, BigDecimal> family = new TreeMap<>();
        for (int i = -300; i <= 60; i++) {
            family.put(day.plusDays(i), BigDecimal.valueOf(i >= 40 && i < 47 ? 20 : i >= 50 && i < 57 ? 2 : 10));
        }
        FamilyGrowth growth = new FamilyGrowth(family, new TreeMap<>(), last);
        assertThat(growth.of(period(40, 7, 50))).isBetween(1.9, 2.1);
        assertThat(ShortDateRotation.isShortDate(history(null, period(0, 7, 50)), FAMILY, growth::of, null, last))
                .isTrue();
        assertThat(ShortDateRotation.isShortDate(history(null, period(40, 7, 50)), FAMILY, growth::of, null, last))
                .isFalse();
        assertThat(ShortDateRotation.isShortDate(history(null, period(40, 7, 90)), FAMILY, growth::of, null, last))
                .isTrue();
        // Słabszy tydzień rodziny niczego nie podbija.
        assertThat(growth.of(period(50, 7, 30))).isEqualTo(1);
        // Wzrost, który zrobił sam artykuł, się nie liczy.
        TreeMap<LocalDate, BigDecimal> own = new TreeMap<>();
        for (int i = 40; i < 47; i++) {
            own.put(day.plusDays(i), BigDecimal.TEN);
        }
        assertThat(new FamilyGrowth(family, own, last).of(period(40, 7, 70))).isBetween(1.0, 1.1);
    }

    private boolean check(Manual manual, Period... periods) {
        return ShortDateRotation.isShortDate(history(null, periods), FAMILY, p -> 1, manual, last);
    }

    private static History history(Result before, Period... periods) {
        return new History(before, List.of(periods), new TreeMap<>());
    }

    private Period period(int offset, int days, int sold) {
        return new Period(day.plusDays(offset), days, BigDecimal.valueOf(sold), true);
    }
}
