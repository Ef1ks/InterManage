package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.common.component.AmountQuery;
import com.intermanage.backend.common.component.Margin;

/** Kwota wpisana w wyszukiwarkę dokumentów i faktur oraz próg za wysokiej marży. */
class AmountQueryTests {

    @Test
    void decimalIsExactAndWholeNumberCoversItsGrosze() {
        assertThat(AmountQuery.of("1234,56")).isEqualTo(new AmountQuery.Range(new BigDecimal("1234.56"),
                new BigDecimal("1234.56")));
        assertThat(AmountQuery.of("-12.5")).isEqualTo(new AmountQuery.Range(new BigDecimal("12.5"),
                new BigDecimal("12.5")));
        assertThat(AmountQuery.of("150")).isEqualTo(new AmountQuery.Range(new BigDecimal("150"),
                new BigDecimal("150.99")));
    }

    @Test
    void wordsThatAreNotAmountsAreIgnored() {
        assertThat(AmountQuery.of("fv/12")).isNull();
        assertThat(AmountQuery.of("12,345")).isNull();
        assertThat(AmountQuery.of("12345678901")).isNull();
    }

    @Test
    void marginTooHighOverRequiredOrFixedLimit() {
        assertThat(Margin.isTooHigh(new BigDecimal("50"), new BigDecimal("25"))).isTrue();
        assertThat(Margin.isTooHigh(new BigDecimal("49.99"), new BigDecimal("25"))).isFalse();
        assertThat(Margin.isTooHigh(new BigDecimal("60"), null)).isTrue();
        assertThat(Margin.isTooHigh(new BigDecimal("59"), null)).isFalse();
        assertThat(Margin.isTooHigh(null, null)).isFalse();
    }
}
