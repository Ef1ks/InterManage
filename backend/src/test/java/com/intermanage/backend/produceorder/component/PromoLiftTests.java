package com.intermanage.backend.produceorder.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;

import com.intermanage.backend.produceorder.component.PromoLift.Article;
import com.intermanage.backend.produceorder.component.PromoLift.Offer;

/** Mnożnik promocji z ceny znanej z góry. */
class PromoLiftTests {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 17);
    private static final List<LocalDate> DAYS = List.of(DAY, DAY.plusDays(1));
    private static final Offset<Double> CLOSE = within(0.001);
    private static final Article CARROT = new Article("CARROT", 100, 3);

    private static Offer leaflet(String itm8, double price) {
        return new Offer(itm8, DAY, DAY, price, 0, true);
    }

    private static Offer list(String itm8, double price, double regular) {
        return new Offer(itm8, DAY, DAY, price, regular, false);
    }

    private static Map<LocalDate, Double> lifts(List<Article> articles, List<Offer> offers) {
        return PromoLift.of(articles, offers, Map.of(), DAYS);
    }

    @Test
    void salesGrowAsThePriceFalls() {
        assertThat(lifts(List.of(CARROT), List.of(leaflet("CARROT", 2))).get(DAY)).isCloseTo(1.05 * 1.5, CLOSE);
        assertThat(lifts(List.of(CARROT), List.of(leaflet("CARROT", 1))).get(DAY)).isCloseTo(1.05 * 3, CLOSE);
        // Bez niższej ceny zostaje sama gazetka.
        assertThat(lifts(List.of(CARROT), List.of(leaflet("CARROT", 4))).get(DAY)).isCloseTo(1.05, CLOSE);
    }

    /** 3 zł za kilogram i 3 grosze z listy promocji albo cena sztuki policzona na kilogram ze skrzynki. */
    @Test
    void impossiblePriceIsUnknown() {
        assertThat(lifts(List.of(CARROT), List.of(leaflet("CARROT", 0.03)))).isEmpty();
        List<Article> articles = List.of(new Article("LOOSE", 90, 3), new Article("BAG", 10, 3));
        assertThat(lifts(articles, List.of(leaflet("LOOSE", 0.03), leaflet("BAG", 1))).get(DAY))
                .isCloseTo(0.9 + 0.1 * 1.05 * 3, CLOSE);
    }

    @Test
    void onlyDaysWithKnownPriceHaveLift() {
        assertThat(lifts(List.of(CARROT), List.of(leaflet("CARROT", 1)))).containsOnlyKeys(DAY);
        assertThat(lifts(List.of(CARROT), List.of(leaflet("CARROT", 0)))).isEmpty();
        assertThat(lifts(List.of(new Article("CARROT", 0, 3)), List.of(leaflet("CARROT", 1)))).isEmpty();
    }

    /** Lista promocji pokazuje cenę z półki, wyższą niż zwykła, a gazetka cenę z kartą. */
    @Test
    void cardPriceWinsWithShelfPrice() {
        assertThat(lifts(List.of(CARROT), List.of(list("CARROT", 3.99, 2.99), leaflet("CARROT", 1))).get(DAY))
                .isCloseTo(1.05 * 3, CLOSE);
    }

    @Test
    void smallArticleMovesTheKindOnlyALittle() {
        List<Article> articles = List.of(new Article("LOOSE", 90, 3), new Article("BAG", 10, 3));
        assertThat(lifts(articles, List.of(leaflet("BAG", 1))).get(DAY)).isCloseTo(0.9 + 0.1 * 1.05 * 3, CLOSE);
        assertThat(lifts(articles, List.of(leaflet("LOOSE", 1))).get(DAY)).isCloseTo(0.1 + 0.9 * 1.05 * 3, CLOSE);
    }

    /** Osiem odmian jabłek z formularza to dla sklepu jedno „JABŁKO LUZ”. */
    @Test
    void unsoldArticlesCountOnceAsTheMainOne() {
        List<Article> apples = List.of(new Article("LOOSE", 90, 3), new Article("TRAY", 10, 7), new Article("GALA", 0, 4));
        double once = 0.1 + 0.9 * 1.05 * 1.5;
        assertThat(lifts(apples, List.of(leaflet("GALA", 2))).get(DAY)).isCloseTo(once, CLOSE);
        assertThat(lifts(apples, List.of(leaflet("GALA", 2), leaflet("IDARED", 2), leaflet("LIGOL", 2))).get(DAY))
                .isCloseTo(once, CLOSE);
        // Główny artykuł ma własną cenę, a droższa odmiana niczego nie dolicza.
        assertThat(lifts(apples, List.of(leaflet("LOOSE", 2), leaflet("GALA", 1))).get(DAY)).isCloseTo(once, CLOSE);
        assertThat(lifts(apples, List.of(leaflet("GALA", 9))).get(DAY)).isCloseTo(0.1 + 0.9 * 1.05, CLOSE);
    }

    @Test
    void leafletOfAnotherStoreCountsOnlyWithoutOwn() {
        Map<LocalDate, Double> national = Map.of(DAY, 1d);
        assertThat(PromoLift.of(List.of(CARROT), List.of(list("CARROT", 3.99, 2.99)), national, DAYS).get(DAY))
                .isCloseTo(1.05 * 3, CLOSE);
        assertThat(PromoLift.of(List.of(CARROT), List.of(), national, DAYS).get(DAY)).isCloseTo(1.05 * 3, CLOSE);
        assertThat(PromoLift.of(List.of(CARROT), List.of(leaflet("CARROT", 1.5)), national, DAYS).get(DAY))
                .isCloseTo(1.05 * 2, CLOSE);
    }
}
