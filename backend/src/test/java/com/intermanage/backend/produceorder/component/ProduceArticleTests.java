package com.intermanage.backend.produceorder.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.produceorder.repository.ProduceSalesRepository;

/** Kilogramy czy sztuki i ile waży opakowanie. */
class ProduceArticleTests {

    private static ProduceArticle article(String name, String ean, String unit, String netContent, Boolean fractional) {
        ProduceSalesRepository.Article row = mock(ProduceSalesRepository.Article.class);
        when(row.getItm8()).thenReturn("0000000000001");
        when(row.getName()).thenReturn(name);
        when(row.getEan()).thenReturn(ean);
        when(row.getUnit()).thenReturn(unit);
        when(row.getNetContent()).thenReturn(new BigDecimal(netContent));
        when(row.getFractional()).thenReturn(fractional);
        return ProduceArticle.of(row);
    }

    /** Nowy grejpfrut z 10023: zawartość 7 kg to skrzynka, a dwie pierwsze sprzedaże były po równym kilogramie. */
    @Test
    void crateWeightIsNotPackWeight() {
        ProduceArticle grapefruit = article("GRAPEFRUIT CZERWONY SANLUCAR", "2156430000000", "kg", "7.000", false);
        assertThat(grapefruit.weighed()).isTrue();
        assertThat(grapefruit.kilograms()).isTrue();
        assertThat(grapefruit.factor()).isEqualByComparingTo("1");
    }

    @Test
    void packsKeepTheirWeight() {
        ProduceArticle tomato = article("POMIDOR SLIWKOWY SZT 500G", "2486314000000", "kg", "0.500", false);
        assertThat(tomato.weighed()).isFalse();
        assertThat(tomato.factor()).isEqualByComparingTo("0.5");
        // Zwykły kod kreskowy i krótki kod z kasy: worek jest workiem, choćby ważył 5 kg.
        assertThat(article("ZIEMNIAKI WOREK 5KG", "5907622900464", "kg", "5.000", false).factor())
                .isEqualByComparingTo("5");
        assertThat(article("ZIEMNIAKI OPAK. 5KG", "0000000002344", "kg", "5.000", false).factor())
                .isEqualByComparingTo("5");
        assertThat(article("MARCHEW LUZ", "2194050000000", "kg", "1.000", true).weighed()).isTrue();
    }
}
