package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.dataentry.entity.PriceRoundingRule;
import com.intermanage.backend.pricecheck.service.ShelfPriceService;

/** Ceny na półce: marża poniżej wymaganej tylko przez zaokrąglenie sklepu nie trafia do raportu. */
class ShelfPriceRoundingTests {

    private static final List<PriceRoundingRule> RULES = List.of(
            new PriceRoundingRule(null, new BigDecimal("0"), new BigDecimal("10"), new BigDecimal("0.49"), null),
            new PriceRoundingRule(null, new BigDecimal("10"), null, new BigDecimal("0.99"), null));

    private static boolean only(String shelf, String minimum) {
        return ShelfPriceService.onlyRounding(RULES, new BigDecimal(shelf), new BigDecimal(minimum));
    }

    @Test
    void stepBelowWithStoreEndingIsAccepted() {
        assertThat(only("25.99", "26.05")).isTrue();
        assertThat(only("26.99", "26.99")).isTrue();
        assertThat(only("3.49", "3.60")).isTrue();
    }

    @Test
    void wrongEndingOrMoreThanOneStepIsReported() {
        assertThat(only("24.99", "26.05")).isFalse();
        assertThat(only("25.89", "26.05")).isFalse();
        assertThat(only("3.29", "3.40")).isFalse();
    }

    @Test
    void withoutRulesNothingIsAccepted() {
        assertThat(ShelfPriceService.onlyRounding(List.of(), new BigDecimal("25.99"), new BigDecimal("26.00")))
                .isFalse();
    }
}
