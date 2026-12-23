package com.intermanage.backend.produceorder.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.produceorder.component.ProduceDemand.Basis;
import com.intermanage.backend.produceorder.component.ProduceDemand.Forecast;
import com.intermanage.backend.produceorder.component.ProduceDemand.Key;
import com.intermanage.backend.produceorder.component.ProduceDemand.StoreSales;
import com.intermanage.backend.staff.component.ScheduleCalendar;

/** Prognoza warzyw: poziom, dzień tygodnia, sezon, braki towaru, promocje i święta, na sprzedaży bez bazy. */
class ProduceDemandTests {

    private static final Key KIND = new Key("borowka", true);
    /** Niedziela z dala od świąt. */
    private static final LocalDate LAST = LocalDate.of(2026, 9, 27);
    private static final List<LocalDate> WEEK = LAST.plusDays(1).datesUntil(LAST.plusDays(8)).toList();

    private static NavigableMap<LocalDate, Double> days(LocalDate from, LocalDate to,
            ToDoubleFunction<LocalDate> value) {
        NavigableMap<LocalDate, Double> result = new TreeMap<>();
        from.datesUntil(to.plusDays(1)).forEach(day -> {
            double quantity = value.applyAsDouble(day);
            if (quantity > 0) {
                result.put(day, quantity);
            }
        });
        return result;
    }

    private static StoreSales store(ToDoubleFunction<LocalDate> kind, Set<LocalDate> promotions) {
        Map<Key, NavigableMap<LocalDate, Double>> kinds = new HashMap<>();
        kinds.put(KIND, days(LAST.minusDays(450), LAST, kind));
        return new StoreSales(days(LAST.minusDays(450), LAST, day -> 1000), kinds, Map.of(KIND.kindId(), promotions));
    }

    private static Forecast forecast(StoreSales own, List<StoreSales> others, int[] calendar) {
        return new ProduceDemand(own, others, LAST, WEEK.getLast()).forecast(KIND, calendar, WEEK);
    }

    private static boolean thisYear(LocalDate day) {
        return day.isAfter(LAST.minusDays(100));
    }

    @Test
    void steadySalesKeepTheirWeekdays() {
        Forecast forecast = forecast(store(day -> day.getDayOfWeek() == DayOfWeek.SATURDAY ? 20 : 10, Set.of()),
                List.of(), null);
        assertThat(forecast.basis()).isEqualTo(Basis.RECENT);
        assertThat(forecast.sum(WEEK)).isCloseTo(80, within(4d));
        assertThat(forecast.days().get(WEEK.get(5))).isGreaterThan(1.4 * forecast.days().get(WEEK.get(1)));
    }

    @Test
    void shapeOfLastYearMovesThisYearsLevel() {
        // Rok temu w tym tygodniu sprzedaż skoczyła 3 razy (wygładzona i liczona w części, więc widać mniej); teraz poziom jest
        // dwa razy wyższy.
        LocalDate change = WEEK.getFirst().minusDays(364 + 5);
        StoreSales own = store(day -> thisYear(day) ? 20 : day.isBefore(change) ? 10 : 30, Set.of());
        Forecast forecast = forecast(own, List.of(), null);
        assertThat(forecast.seasonFactor()).isBetween(1.2, 1.8);
        assertThat(forecast.sum(WEEK)).isBetween(7 * 20 * 1.2, 7 * 20 * 1.8);
    }

    @Test
    void calendarLeadsWhenThereIsNoHistory() {
        int[] ending = {0, 0, 0, 0, 0, 50, 100, 100, 100, 20, 0, 0};
        StoreSales own = store(day -> thisYear(day) ? 10 : 0, Set.of());
        Forecast forecast = forecast(own, List.of(), ending);
        assertThat(forecast.yearAgoDays()).isZero();
        assertThat(forecast.seasonFactor()).isBetween(0.5, 0.95);
    }

    @Test
    void emptyShelfIsNotLowDemand() {
        Set<LocalDate> missing = Set.copyOf(LAST.minusDays(9).datesUntil(LAST.minusDays(6)).toList());
        Forecast forecast = forecast(store(day -> missing.contains(day) ? 0 : 10, Set.of()), List.of(), null);
        assertThat(forecast.sum(WEEK)).isBetween(63d, 71d);
        // Dłuższa cisza to już po części mniejszy popyt, ale nie zero.
        Set<LocalDate> longer = Set.copyOf(LAST.minusDays(9).datesUntil(LAST.minusDays(4)).toList());
        forecast = forecast(store(day -> longer.contains(day) ? 0 : 10, Set.of()), List.of(), null);
        assertThat(forecast.sum(WEEK)).isBetween(55d, 65d);
    }

    @Test
    void articleBackInOfferCountsFromItsReturn() {
        LocalDate back = LAST.minusDays(7);
        Forecast forecast = forecast(store(day -> day.isBefore(back) ? 0 : 10, Set.of()), List.of(), null);
        // Osiem dni to za mało, żeby od razu zamawiać całość; przed powrotem było zero, więc średnia dałaby około 10.
        assertThat(forecast.sum(WEEK)).isBetween(45d, 70d);
    }

    @Test
    void rareSalesStayRare() {
        Forecast forecast = forecast(store(day -> day.toEpochDay() % 7 == 0 ? 1 : 0, Set.of()), List.of(), null);
        assertThat(forecast.sum(WEEK)).isBetween(0.6, 1.5);
    }

    /** Kilka sprzedaży i cisza (bakalie po świętach): to nie jest brak codziennego towaru. */
    @Test
    void shortBurstIsNotDailyDemand() {
        Set<LocalDate> burst = Set.copyOf(LAST.minusDays(16).datesUntil(LAST.minusDays(11)).toList());
        Forecast forecast = forecast(store(day -> burst.contains(day) ? 10 : 0, Set.of()), List.of(), null);
        assertThat(forecast.sum(WEEK)).isLessThan(70 * 0.4);
    }

    @Test
    void promotionRaisesOnlyItsDays() {
        Set<LocalDate> past = Set.copyOf(LAST.minusDays(13).datesUntil(LAST.minusDays(6)).toList());
        StoreSales regular = store(day -> past.contains(day) ? 30 : 10, past);
        Forecast without = forecast(regular, List.of(), null);
        assertThat(without.sum(WEEK)).isCloseTo(70, within(4d));
        assertThat(without.promoFactor()).isEqualTo(1);

        Set<LocalDate> both = new java.util.HashSet<>(past);
        both.addAll(WEEK);
        Forecast promoted = forecast(store(day -> past.contains(day) ? 30 : 10, both), List.of(), null);
        // Ceny nie znamy, więc 1,25×, a 8 niedawnych dni po 3× poprawia to do około 2,1×.
        assertThat(promoted.promoFactor()).isBetween(1.9, 2.4);
        assertThat(promoted.sum(WEEK)).isBetween(70 * 1.9, 70 * 2.4);
    }

    /** Marchew z kartą 17.12.2026: pierwsza głęboka obniżka, więc mnożnik musi dać sama cena, bez historii. */
    @Test
    void deeperPriceCutRaisesTheForecastBeforeItStarts() {
        Set<LocalDate> promotion = Set.copyOf(WEEK);
        StoreSales own = store(day -> 10, promotion);
        assertThat(forecast(own, List.of(), null).promoFactor()).isCloseTo(1.25, within(0.01));
        assertThat(forecast(own.withLifts(lifts(WEEK, 1.5)), List.of(), null).promoFactor()).isCloseTo(1.5, within(0.01));
        Forecast deep = forecast(own.withLifts(lifts(WEEK, 3)), List.of(), null);
        assertThat(deep.promoFactor()).isCloseTo(3, within(0.01));
        assertThat(deep.sum(WEEK)).isCloseTo(210, within(12d));
        // Mnożnik dotyczy tylko dni promocji.
        assertThat(forecast(store(day -> 10, Set.of()).withLifts(lifts(WEEK, 3)), List.of(), null).sum(WEEK))
                .isCloseTo(70, within(4d));
    }

    @Test
    void pastPromotionsCorrectThePriceEffect() {
        List<LocalDate> past = LAST.minusDays(13).datesUntil(LAST.minusDays(6)).toList();
        Set<LocalDate> both = new java.util.HashSet<>(past);
        both.addAll(WEEK);
        Map<Key, Map<LocalDate, Double>> lifts = lifts(both, 2);
        double weak = forecast(store(day -> past.contains(day) ? 12 : 10, both).withLifts(lifts), List.of(), null)
                .promoFactor();
        double expected = forecast(store(day -> past.contains(day) ? 20 : 10, both).withLifts(lifts), List.of(), null)
                .promoFactor();
        double strong = forecast(store(day -> past.contains(day) ? 40 : 10, both).withLifts(lifts), List.of(), null)
                .promoFactor();
        assertThat(expected).isCloseTo(2, within(0.15));
        assertThat(weak).isBetween(1.2, 1.8);
        assertThat(strong).isBetween(2.5, 3.7);
    }

    private static Map<Key, Map<LocalDate, Double>> lifts(java.util.Collection<LocalDate> days, double lift) {
        return Map.of(KIND, days.stream().collect(Collectors.toMap(day -> day, day -> lift)));
    }

    @Test
    void ongoingPromotionLearnsFromItsOwnDays() {
        // Jak mandarynki w grudniu 2026: obniżka z 11 zł na 3,5 zł, od 5 dni schodzi 8 razy więcej, promocja trwa dalej.
        Set<LocalDate> promotion = new java.util.HashSet<>(LAST.minusDays(4).datesUntil(LAST.plusDays(1)).toList());
        promotion.addAll(WEEK);
        Forecast forecast = forecast(store(day -> promotion.contains(day) ? 80 : 10, promotion)
                .withLifts(lifts(promotion, 1.05 * 11 / 3.5)), List.of(), null);
        assertThat(forecast.promoFactor()).isGreaterThan(5);
        assertThat(forecast.sum(WEEK)).isGreaterThan(7 * 10 * 5);
    }

    /** Ziemniaki luzem z września 2026: tanieją bez żadnej promocji i nikt nie wie, do kiedy. */
    @Test
    void lowPriceWithoutPromotionGoesOn() {
        Set<LocalDate> cheap = Set.copyOf(LAST.minusDays(5).datesUntil(LAST.plusDays(1)).toList());
        ToDoubleFunction<LocalDate> sales = day -> cheap.contains(day) ? 60 : 10;
        assertThat(cheaper(sales, cheap, Set.of()).sum(WEEK)).isGreaterThan(70 * 2.5);
        // Ta sama obniżka z listy promocji, która skończyła się wczoraj: od jutra zwykła cena.
        Forecast ended = cheaper(sales, cheap, cheap);
        assertThat(ended.sum(WEEK)).isCloseTo(70, within(7d));
        assertThat(ended.promoFactor()).isEqualTo(1);
        // Cena już wróciła albo towaru od kilku dni nie ma.
        Set<LocalDate> before = Set.copyOf(LAST.minusDays(9).datesUntil(LAST.minusDays(3)).toList());
        assertThat(cheaper(day -> before.contains(day) ? 60 : 10, before, Set.of()).sum(WEEK)).isCloseTo(70, within(7d));
        assertThat(cheaper(day -> before.contains(day) ? 60 : day.isAfter(LAST.minusDays(4)) ? 0 : 10, before, Set.of())
                .promoFactor()).isEqualTo(1);
    }

    private static Forecast cheaper(ToDoubleFunction<LocalDate> kind, Set<LocalDate> discounts,
            Set<LocalDate> promotions) {
        StoreSales sales = store(kind, promotions);
        return forecast(new StoreSales(sales.department(), sales.kinds(), sales.promotions(), Map.of(KIND, discounts),
                Map.of()), List.of(), null);
    }

    @Test
    void singleHugePurchaseDoesNotRaiseTheOrder() {
        LocalDate company = LAST.minusDays(2);
        Forecast forecast = forecast(store(day -> day.equals(company) ? 400 : 10, Set.of()), List.of(), null);
        assertThat(forecast.sum(WEEK)).isLessThan(95);
    }

    @Test
    void otherStoresSuggestWhatWeDoNotSell() {
        StoreSales other = store(day -> 10, Set.of());
        // Nasze stoisko jest dwa razy mniejsze.
        StoreSales own = new StoreSales(days(LAST.minusDays(450), LAST, day -> 500), Map.of(), Map.of());
        Forecast forecast = forecast(own, List.of(other), null);
        assertThat(forecast.basis()).isEqualTo(Basis.OTHER_STORES);
        assertThat(forecast.sellingStores()).isEqualTo(1);
        assertThat(forecast.sum(WEEK)).isCloseTo(35, within(3d));
        assertThat(forecast(own, List.of(), null)).isNull();
    }

    @Test
    void doesNotReadSalesAfterOrder() {
        StoreSales known = store(day -> 10, Set.of());
        StoreSales withFuture = store(day -> 10, Set.of());
        WEEK.forEach(day -> {
            withFuture.department().put(day, 9000d);
            withFuture.kinds().get(KIND).put(day, 500d);
        });
        assertThat(forecast(withFuture, List.of(), null).sum(WEEK))
                .isEqualTo(forecast(known, List.of(), null).sum(WEEK));
    }

    @Test
    void easterMovesWithTheCalendar() {
        // Wielkanoc 2026: 5 kwietnia, 2025: 20 kwietnia.
        assertThat(ProduceSeason.yearAgo(LocalDate.of(2026, 4, 3))).isEqualTo(LocalDate.of(2025, 4, 18));
        assertThat(ProduceSeason.yearAgo(LocalDate.of(2026, 12, 23))).isEqualTo(LocalDate.of(2025, 12, 23));
        assertThat(ProduceSeason.yearAgo(LocalDate.of(2026, 9, 23))).isEqualTo(LocalDate.of(2025, 9, 24));
        int[] months = {0, 100, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
        assertThat(ProduceSeason.demand(months, LocalDate.of(2026, 2, 15))).isEqualTo(100);
        assertThat(ProduceSeason.demand(months, LocalDate.of(2026, 3, 1))).isCloseTo(50, within(1d));
    }

    /** Sezon jak w życiu (fala roczna, tydzień, szum, inny poziom niż rok temu): lepiej niż średnia z 4 tygodni. */
    @Test
    void beatsFourWeekAverageOnSeasonalSales() {
        double modelError = 0;
        double averageError = 0;
        for (int seed = 0; seed < 30; seed++) {
            Random random = new Random(seed);
            double phase = random.nextDouble() * 365;
            Map<LocalDate, Double> truth = new HashMap<>();
            LAST.minusDays(450).datesUntil(WEEK.getLast().plusDays(1)).forEach(day -> {
                double season = 1 + 0.8 * Math.sin(2 * Math.PI * (day.getDayOfYear() - phase) / 365);
                double weekday = day.getDayOfWeek().getValue() >= 5 ? 1.5 : 0.8;
                truth.put(day, (thisYear(day) ? 30 : 22) * season * weekday * (0.75 + random.nextDouble() * 0.5));
            });
            double sold = WEEK.stream().mapToDouble(truth::get).sum();
            modelError += Math.abs(forecast(store(truth::get, Set.of()), List.of(), null).sum(WEEK) - sold);
            averageError += Math.abs(
                    LAST.minusDays(27).datesUntil(LAST.plusDays(1)).mapToDouble(truth::get).sum() / 4 - sold);
        }
        assertThat(modelError).isLessThan(averageError * 0.7);
    }

    @Test
    void lastDaysBeforeChristmasIgnoreTheWeekday() {
        // 23.12.2026 to środa, a 23.12.2025 był wtorek. Słaba środa i mocny wtorek nie zmieniają zakupów przed Wigilią.
        double same = beforeChristmas(1, 1);
        assertThat(same).isGreaterThan(18);
        assertThat(beforeChristmas(1.5, 0.5)).isCloseTo(same, within(0.1 * same));
    }

    @Test
    void tradingSundayBeforeChristmasIsLoweredOnce() {
        // 21.12.2025: zwykła niedziela 20, handlowa 8; bez dnia tygodnia mnożnik handlowej obniżałby zwykły dzień do 4.
        LocalDate asOf = LocalDate.of(2025, 12, 19);
        LocalDate day = LocalDate.of(2025, 12, 21);
        ToDoubleFunction<LocalDate> pattern = date -> ScheduleCalendar.isTradingSunday(date) ? 0.8
                : date.getDayOfWeek() == DayOfWeek.SUNDAY ? 2 : 1;
        Map<Key, NavigableMap<LocalDate, Double>> kinds = new HashMap<>();
        kinds.put(KIND, days(asOf.minusDays(450), asOf, date -> 10 * pattern.applyAsDouble(date)));
        StoreSales own = new StoreSales(days(asOf.minusDays(450), asOf, date -> 1000 * pattern.applyAsDouble(date)),
                kinds, Map.of());
        Forecast forecast = new ProduceDemand(own, List.of(), asOf, day).forecast(KIND, null, List.of(day));
        assertThat(forecast.days().get(day)).isCloseTo(8, within(1.5));
    }

    /** Prognoza na 23.12.2026, gdy zwykły dzień to 10, a ostatnie dni przed Wigilią 30. */
    private static double beforeChristmas(double tuesday, double wednesday) {
        LocalDate asOf = LocalDate.of(2026, 12, 19);
        LocalDate day = LocalDate.of(2026, 12, 23);
        ToDoubleFunction<LocalDate> pattern = date -> ScheduleCalendar.isClosed(date) ? 0
                : ProduceSeason.isFeastEve(date) ? 3
                : date.getDayOfWeek() == DayOfWeek.TUESDAY ? tuesday
                : date.getDayOfWeek() == DayOfWeek.WEDNESDAY ? wednesday : 1;
        Map<Key, NavigableMap<LocalDate, Double>> kinds = new HashMap<>();
        kinds.put(KIND, days(asOf.minusDays(450), asOf, date -> 10 * pattern.applyAsDouble(date)));
        StoreSales own = new StoreSales(days(asOf.minusDays(450), asOf, date -> 1000 * pattern.applyAsDouble(date)),
                kinds, Map.of());
        return new ProduceDemand(own, List.of(), asOf, day).forecast(KIND, null, List.of(day)).days().get(day);
    }

    @Test
    void tradingSundaySellsLikePastTradingSundays() {
        // Jak w 10023: zwykła niedziela dwa razy mocniejsza od dnia, w niedzielę handlową (otwarte sieci) 40% zwykłej.
        LocalDate asOf = LocalDate.of(2026, 6, 20);
        List<LocalDate> days = asOf.plusDays(1).datesUntil(asOf.plusDays(9)).toList();
        ToDoubleFunction<LocalDate> pattern = day -> ScheduleCalendar.isTradingSunday(day) ? 0.8
                : day.getDayOfWeek() == DayOfWeek.SUNDAY ? 2 : 1;
        Map<Key, NavigableMap<LocalDate, Double>> kinds = new HashMap<>();
        kinds.put(KIND, days(asOf.minusDays(450), asOf, day -> 10 * pattern.applyAsDouble(day)));
        StoreSales own = new StoreSales(days(asOf.minusDays(450), asOf, day -> 1000 * pattern.applyAsDouble(day)), kinds,
                Map.of());
        Forecast forecast = new ProduceDemand(own, List.of(), asOf, days.getLast()).forecast(KIND, null, days);
        LocalDate normal = LocalDate.of(2026, 6, 21);
        LocalDate trading = LocalDate.of(2026, 6, 28);
        assertThat(forecast.days().get(normal)).isCloseTo(20, within(2d));
        assertThat(forecast.days().get(trading)).isCloseTo(8, within(1.5));
        assertThat(forecast.days().get(LocalDate.of(2026, 6, 22))).isCloseTo(10, within(1.5));
    }

    @Test
    void cheaperDaysAreDiscounts() {
        NavigableMap<LocalDate, Double> prices = days(LAST.minusDays(60), LAST, day -> 16);
        List<LocalDate> cut = LAST.minusDays(30).datesUntil(LAST.minusDays(24)).toList();
        cut.forEach(day -> prices.put(day, 10d));
        prices.put(LAST.minusDays(10), 14.5);
        assertThat(ProduceDemand.discountDays(prices)).containsExactlyInAnyOrderElementsOf(cut);
    }

    @Test
    void lastYearPriceCutIsNotSeason() {
        // Rok temu w tym tygodniu kilogram był dużo tańszy i schodziło 4 razy więcej (papryka czerwona przed świętami
        // 2025); w tym roku tej promocji nie ma, więc sezonu też nie.
        Set<LocalDate> cut = WEEK.stream().map(day -> day.minusDays(364)).collect(Collectors.toSet());
        Map<Key, NavigableMap<LocalDate, Double>> kinds = new HashMap<>();
        kinds.put(KIND, days(LAST.minusDays(450), LAST, day -> cut.contains(day) ? 40 : 10));
        NavigableMap<LocalDate, Double> department = days(LAST.minusDays(450), LAST, day -> 1000);
        Forecast seen = new ProduceDemand(new StoreSales(department, kinds, Map.of()), List.of(), LAST, WEEK.getLast())
                .forecast(KIND, null, WEEK);
        Forecast discounted = new ProduceDemand(new StoreSales(department, kinds, Map.of(), Map.of(KIND, cut),
                Map.of()), List.of(), LAST, WEEK.getLast()).forecast(KIND, null, WEEK);
        assertThat(seen.sum(WEEK)).isGreaterThan(7 * 10 * 1.3);
        assertThat(discounted.sum(WEEK)).isCloseTo(70, within(7d));
    }

    @Test
    void lossesLowerTheOrder() {
        assertThat(OrderQuantity.lossFactor(0)).isEqualTo(1);
        assertThat(OrderQuantity.lossFactor(0.04)).isCloseTo(1.02, within(0.001));
        assertThat(OrderQuantity.lossFactor(0.15)).isCloseTo(0.95, within(0.001));
        assertThat(OrderQuantity.lossFactor(0.9)).isCloseTo(0.85, within(0.001));
    }

    /** Dwa dni do następnej dostawy, odchylenie dnia 20, zwykły dzień 100. */
    private static double buffer(Integer shelfLife, double expected) {
        return OrderQuantity.buffer(20, 2, shelfLife, expected, 100);
    }

    @Test
    void bufferGrowsUntilTheNextPieceWouldRatherSpoil() {
        // Trwałość 5 dni: do dostawy psuje się 4%, więc sprzedaż nie ma przekroczyć zamówienia w 0,7/0,74 = 94,6% przypadków.
        double error = Math.sqrt(1.1 * 20 * 20 * 3 + 0.145 * 300 * 300);
        double times = 1.3 + (0.7 / 0.74 - 0.9) / 0.05 * 0.6;
        assertThat(buffer(5, 200)).isCloseTo(times * error, within(0.001));
        assertThat(buffer(null, 200)).isEqualTo(buffer(5, 200));
        assertThat(buffer(2, 200)).isPositive().isLessThan(buffer(5, 200));
        assertThat(buffer(21, 200)).isGreaterThan(buffer(5, 200));
        // Rzadsze dostawy: nadmiar dłużej leży, ale prognoza na więcej dni bardziej się myli.
        assertThat(OrderQuantity.buffer(20, 3, 21, 300, 100)).isGreaterThan(buffer(21, 200));
    }

    @Test
    void bufferGrowsWithForecast() {
        // Przed świętami prognoza 4 razy większa od zwykłej, więc zapas też, ale przypadkowe wahania dni rosną wolniej.
        assertThat(buffer(21, 800)).isGreaterThan(3 * buffer(21, 200)).isLessThan(4 * buffer(21, 200));
        // Bez prognozy nie zamawiamy samego zapasu.
        assertThat(buffer(21, 0)).isZero();
    }

    @Test
    void ordersAreRounded() {
        assertThat(OrderQuantity.round(3.46, true)).isEqualByComparingTo("3.5");
        assertThat(OrderQuantity.round(13.46, true)).isEqualByComparingTo("13");
        assertThat(OrderQuantity.round(-2, false)).isEqualByComparingTo("0");
    }
}
