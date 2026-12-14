package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.basedelivery.component.BaseDifferences;
import com.intermanage.backend.basedelivery.component.BaseDifferences.Difference;

/** Wartość różnic, od której zależy automatyczne zakończenie dostawy z bazy (poniżej 1 zł). */
class BaseDifferencesValueTests {

    @Test
    void sumsQuantityAndPriceDifferencesWithoutSign() {
        List<Difference> differences = List.of(
                // brak 2 szt. po 0,15 zł = 0,30
                new Difference("missing", "1", null, "A", List.of(), 2, 0.0, 0.15, null),
                // nadwyżka 1 szt. po 0,20 zł = 0,20 (nie znosi braku)
                new Difference("extra", "2", null, "B", List.of(), 0, 1.0, null, 0.20),
                // cena 2,49 kontra 2,48 przy 30 szt. = 0,30
                new Difference("price", "3", null, "C", List.of(), 30, null, 2.49, 2.48));

        assertThat(BaseDifferences.value(differences)).isEqualByComparingTo("0.80");
        assertThat(BaseDifferences.value(differences)).isLessThan(BigDecimal.ONE);
    }

    @Test
    void bigOrUnpricedDifferenceIsNotSmall() {
        assertThat(BaseDifferences.value(List.of(
                new Difference("quantity", "1", null, "A", List.of(), 10, 8.0, 3.50, 3.50))))
                .isEqualByComparingTo("7.00");
        assertThat(BaseDifferences.value(List.of(
                new Difference("missing", "1", null, "A", List.of(), 1, 0.0, null, null)))).isNull();
    }
}
