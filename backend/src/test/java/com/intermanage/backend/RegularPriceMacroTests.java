package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.produce.component.RegularPriceMacro;

/** Makro ceny zwykłej artykułu w promocji: taryfa sprzedaży od dziś, bez Promo i bez daty końca. */
class RegularPriceMacroTests {

    @Test
    void setsRegularPriceFromTodayWithoutPromo() {
        String macro = RegularPriceMacro.build(List.of(new RegularPriceMacro.Item("5900000000017",
                "0000011111111", new BigDecimal("4.9"), RegularPriceMacro.vatCode(new BigDecimal("5.00")))),
                LocalDate.of(2026, 12, 10));

        assertThat(macro).contains("# Ceny zwykłe artykułów w promocji: 1")
                .contains("^a5900000000017{Enter}")
                .contains("^0*11111111$")
                .contains("^a101226{Tab}")
                .contains("^a6{Tab}")
                .contains("^a4,90{Tab}")
                .contains("|^nie$")
                .endsWith("\r\n");
        assertThat(macro.lines().filter(line -> line.startsWith("WINMIN|"))).hasSize(1);
    }

    @Test
    void mapsVatPercentToMercalysCode() {
        assertThat(RegularPriceMacro.vatCode(new BigDecimal("23"))).isEqualTo("1");
        assertThat(RegularPriceMacro.vatCode(new BigDecimal("8.00"))).isEqualTo("2");
        assertThat(RegularPriceMacro.vatCode(new BigDecimal("5"))).isEqualTo("6");
        assertThat(RegularPriceMacro.vatCode(BigDecimal.ZERO)).isNull();
        assertThat(RegularPriceMacro.vatCode(null)).isNull();
    }
}
