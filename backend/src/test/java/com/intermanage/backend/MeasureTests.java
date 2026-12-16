package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.dataentry.component.LooseGoods;
import com.intermanage.backend.dataentry.component.Measure;

/** Rodzaj sprzedaży, waga i miara w nazwie nowego artykułu (Wprowadzanie danych). */
class MeasureTests {

    @Test
    void parsesMeasureFromInvoiceNames() {
        assertMeasure("Chleb Wyborny 150g", "kg", "0.150", "150G");
        assertMeasure("Sok jabłkowy 0,5L", "L", "0.500", "500ML");
        assertMeasure("Woda 1500 ml", "L", "1.500", "1,5L");
        assertMeasure("Astro Salami Szlachetne ca.1,75kg, 2St", "kg", "1.750", "1,75KG");
        assertMeasure("Mąka pszenna 1 kg", "kg", "1.000", "1KG");
        // Karton "8/360 g" i "150g/12" nie zmienia sprzedawanej sztuki.
        assertMeasure("Kielbaski wiejskie wsloiku 8/360 g.", "kg", "0.360", "360G");
        assertMeasure("Ferrero Ciastka Kinder DUO 150g/12", "kg", "0.150", "150G");
        // Wielopak: waga to suma.
        assertMeasure("WAFI | Krem dla kota - kurczak [5x14g]", "kg", "0.070", "5X14G");
        assertMeasure("Napój 6 x 1,5 L", "L", "9.000", "6X1,5L");
        assertThat(Measure.parse("Transport")).isNull();
        // "+50gr." to gratis, nie gramy.
        assertThat(Measure.parse("Chusteczki Bella Happy a_150 (100+50gr.)(25)")).isNull();
        assertThat(Measure.piece().label()).isEmpty();
    }

    @Test
    void normalizesNamesForCustomers() {
        Measure cheese = Measure.parse("350g");
        assertThat(Measure.normalizeName("Ser Liliput 350 g.", cheese)).isEqualTo("SER LILIPUT 350G");
        assertThat(Measure.normalizeName("Mleko UHT smak. truskawkowy 0.2 l", Measure.parse("200ml")))
                .isEqualTo("MLEKO UHT SMAK TRUSKAWKOWY 200ML");
        assertThat(Measure.normalizeName("Kiełbaski wiejskie 8/360 g", Measure.parse("360 g")))
                .isEqualTo("KIELBASKI WIEJSKIE 360G");
        assertThat(Measure.normalizeName("Pałeczki owocowe 60g/20szt/", Measure.parse("60g")))
                .isEqualTo("PALECZKI OWOCOWE 60G");
        // Miara z rodzaju i wagi zastępuje tę z nazwy.
        assertThat(Measure.normalizeName("Woda 1500 ml", Measure.of("L", new BigDecimal("1.5"))))
                .isEqualTo("WODA 1,5L");
        assertThat(Measure.normalizeName("Zapalniczka", Measure.piece())).isEqualTo("ZAPALNICZKA");
        assertThat(Measure.of("A.Wa", BigDecimal.ONE).unit()).isEqualTo("kg");
    }

    @Test
    void goodsInvoicedPerKgAreSoldByWeight() {
        assertThat(Measure.fromInvoice("Ser Pleś.Brie La Polle naturalny 1600g", "kg")).satisfies(measure -> {
            assertThat(measure.unit()).isEqualTo("kg");
            assertThat(measure.netContent()).isEqualByComparingTo("1");
        });
        assertThat(Measure.fromInvoice("FILET Z PIERSI KURCZĄT", "kg").netContent()).isEqualByComparingTo("1");
        // Mała paczka fakturowana w kg zostaje sztuką z wagą z nazwy, a "szt" na fakturze nie zmienia miary.
        assertThat(Measure.fromInvoice("Chleb żytni 400g", "kg").netContent()).isEqualByComparingTo("0.4");
        assertThat(Measure.fromInvoice("Ser Pleś.Brie 1600g", "szt").netContent()).isEqualByComparingTo("1.6");
        assertThat(Measure.fromInvoice("Transport", "szt")).isNull();
    }

    @Test
    void looseGoodsHaveNoWeightInName() {
        // Roshen: „FLAKSI cocoa 0.5kg /8bags - PROMO” w kg, podrodzina cukierków na wagę.
        String invoice = "FLAKSI cocoa 0.5kg /8bags - PROMO";
        assertThat(LooseGoods.matches("340104", "kg", "FLAKSI COCOA 500G", invoice)).isTrue();
        assertThat(LooseGoods.matches("010203", "szt", "FLAKSI COCOA LUZ 500G", invoice)).isTrue();
        assertThat(LooseGoods.withoutMeasure("FLAKSI COCOA LUZ 500G")).isEqualTo("FLAKSI COCOA LUZ");
        assertThat(LooseGoods.withoutMeasure("CUKIERKI JUICE MIX 1KG LUZ")).isEqualTo("CUKIERKI JUICE MIX LUZ");
        assertThat(LooseGoods.withoutMeasure("500G")).isEqualTo("500G");
        // Worek cukierków na sztuki jest na luz, a małe opakowanie na sztuki nie.
        assertThat(LooseGoods.matches("340105", "szt", "MIESZANKA WEDLOWSKA 3KG")).isTrue();
        assertThat(LooseGoods.matches("340104", "szt", "LIZAK TESSA 30G")).isFalse();
        assertThat(LooseGoods.matches("010203", "kg", "PLATKI 500G")).isFalse();
        // Piwo „luz” to pojedyncza butelka, a LUZAK to nie luz.
        assertThat(LooseGoods.matches("690503", "szt", "PIWO JASNE LUZ 500ML")).isFalse();
        assertThat(LooseGoods.matches("690502", "szt", "PIWO LUZAK")).isFalse();
    }

    @Test
    void cartonOfMultipacksDependsOnInvoiceQuantity() {
        String trooper = "Piwo Crew Republic Trooper 6x4x0,5 L PUSZKA_DRS";
        assertMeasure(trooper, "L", "0.500", "500ML");
        assertThat(Measure.fromInvoice(trooper, "szt", new BigDecimal("24")).label()).isEqualTo("500ML");
        assertThat(Measure.fromInvoice(trooper, "szt", new BigDecimal("48")).label()).isEqualTo("500ML");
        assertThat(Measure.fromInvoice(trooper, "szt", new BigDecimal("6")).label()).isEqualTo("4X500ML");
        assertThat(Measure.fromInvoice(trooper, "szt", null).label()).isEqualTo("500ML");
        assertThat(Measure.normalizeName(trooper, Measure.parse(trooper)))
                .isEqualTo("PIWO CREW REPUBLIC TROOPER PUSZKA DRS 500ML");
    }

    private static void assertMeasure(String name, String unit, String netContent, String label) {
        Measure measure = Measure.parse(name);
        assertThat(measure).as(name).isNotNull();
        assertThat(measure.unit()).as(name).isEqualTo(unit);
        assertThat(measure.netContent()).as(name).isEqualByComparingTo(netContent);
        assertThat(measure.label()).as(name).isEqualTo(label);
    }
}
