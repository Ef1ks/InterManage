package com.intermanage.backend.produceorder.component;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.ToDoubleFunction;

import com.intermanage.backend.staff.component.ScheduleCalendar;

/**
 * Prognoza sprzedaży rodzaju warzyw i owoców, dzień po dniu:
 *
 * <pre>poziom × dzień tygodnia × kształt sezonu × promocja</pre>
 *
 * <ul>
 * <li><b>Poziom</b>: ile rodzaju schodzi teraz, ze sprzedaży ostatnich {@link #RECENT_DAYS} dni podzielonej przez
 * pozostałe czynniki; nowsze dni ważą więcej (połowa po {@link #HALF_LIFE} dniach). Dzień, w którym towaru najpewniej nie
 * było, i dzień promocji nie liczą się, bo nie mówią o zwykłym popycie.</li>
 * <li><b>Dzień tygodnia</b>: udział dnia u rodzaju, dociągnięty do całego stoiska, gdy rodzaj ma mało sprzedaży.</li>
 * <li><b>Kształt sezonu</b>: jak zmieniała się sprzedaż między odpowiadającymi dniami rok temu we wszystkich sklepach
 * ({@link ProduceSeason#yearAgo}). Przy małej ilości danych dociągnięty do kalendarza sezonowości. Tylko kształt: poziom
 * jest zawsze tegoroczny, więc sezon, który przyszedł wcześniej niż rok temu, poprawia się sam po kilku dniach.</li>
 * <li><b>Promocja</b>: im taniej, tym więcej ({@link PromoLift}), z poprawką na to, jak rodzaj sprzedawał się w tym
 * sklepie w ostatnich promocjach ({@link #PROMO_PRIOR_DAYS}). Dzień promocji to dzień z
 * list i gazetek albo, w przeszłości, wyraźnie niższa cena ({@link #discountDays}). Niska cena, której nie tłumaczy
 * żadna promocja, trwa w prognozie dalej ({@link #lowPriceLift}).</li>
 * <li><b>Niedziela handlowa</b>: otwarte są wtedy duże sieci, więc sklep sprzedaje tyle, ile w poprzednich niedzielach
 * handlowych wobec zwykłych ({@link ScheduleCalendar#isTradingSunday}); w 10023 około 40% zwykłej niedzieli. W poziomie,
 * dniu tygodnia i historii takie niedziele nie udają zwykłych.</li>
 * </ul>
 */
public final class ProduceDemand {

    public static final int RECENT_DAYS = 56;

    /** Z ilu dni szukamy dawnych niedziel handlowych sklepu. */
    public static final int TRADING_SUNDAY_DAYS = 400;
    /** Zwykłe niedziele do porównania: tyle tygodni przed i po niedzieli handlowej. */
    private static final int TRADING_SUNDAY_WEEKS = 4;
    private static final int MIN_TRADING_SUNDAYS = 2;
    /**
     * Rok temu promocje znamy tylko z ceny (listy i gazetki są w bazie od lipca 2026): dzień, w którym kilogram rodzaju był
     * o tyle tańszy niż zwykle w okolicy, to promocja, a nie sezon. Przy papryce czerwonej przed świętami 2025 (16 zł →
     * 10 zł) skok sprzedaży wyglądał jak sezon i w 2026 dawał trzy razy za dużo.
     */
    private static final double DISCOUNT_PRICE = 0.82;
    private static final int DISCOUNT_WINDOW = 28;
    private static final int DISCOUNT_MIN_DAYS = 5;
    /** Okolica, z której liczy się zwykły udział rodzaju w stoisku, gdy dzień rok temu był promocją. */
    private static final int REGULAR_SHARE_WINDOW = 28;
    private static final int REGULAR_SHARE_MIN_DAYS = 5;

    /** Bez sprzedaży w tylu ostatnich dniach otwarcia rodzaju nie ma teraz w ofercie. */
    private static final int ACTIVE_DAYS = 14;
    private static final double HALF_LIFE = 10;
    /** Po takiej przerwie rodzaj wrócił do oferty: zera sprzed powrotu nie mówią o popycie. */
    private static final int RETURN_GAP = 7;
    /** Brak towaru uzupełnia się w kilka dni; dłuższa cisza to już mniejszy popyt albo wycofanie i liczy się jak zero. */
    private static final int MAX_MISSING_DAYS = 3;
    /**
     * Dni pominięte jako brak towaru liczą się jednak trochę: poziom ze wszystkich dni wchodzi z wagą tylu dni. Przy
     * towarze codziennym nic to nie zmienia, a rzadki, sprzedany kilka razy, nie udaje codziennego.
     */
    private static final double FULL_RANGE_DAYS = 5;
    private static final double DAILY_SELLER = 0.85;
    private static final double FREQUENT_SELLER = 0.6;

    private static final double WEEKDAY_PRIOR_DAYS = 30;
    private static final double HISTORY_PRIOR_DAYS = 20;
    /** Kalendarz z AI podaje popyt z grubsza, więc jego wahania liczą się słabiej. */
    private static final double CALENDAR_POWER = 0.7;
    private static final double CALENDAR_FLOOR = 5;
    /** Dolna granica sprzedaży rok temu (część szczytu), żeby początek sezonu nie dał nieskończonego wzrostu. */
    private static final double HISTORY_FLOOR = 0.05;
    /**
     * Zeszłoroczna zmiana powtarza się tylko w części: jej reszta to przypadek, ceny i pogoda tamtego roku. Boże
     * Narodzenie i Wielkanoc wracają co roku tak samo, więc liczą się w całości.
     */
    private static final double SEASON_POWER = 0.5;
    private static final double MIN_SHAPE = 0.2;
    private static final double MAX_SHAPE = 5;
    private static final int SMOOTHING = 5;
    private static final int HOLIDAY_SMOOTHING = 1;
    private static final double OWN_STORE_WEIGHT = 2;
    /** Część dni zeszłorocznego okresu, które sklep musi mieć w bazie, żeby jego historia się liczyła. */
    private static final double HISTORY_COVERAGE = 0.6;

    /** Mnożnik promocji, której ceny nie znamy; przy znanej liczy go {@link PromoLift}. */
    private static final double PROMO_PRIOR = 1.25;
    /**
     * Ile dni sprzedaży w promocji poprawia mnożnik z ceny o połowę. Sprawdzone 23.12.2026 na pięciu sklepach (3, 5, 7 i 14
     * dni prawie równo).
     */
    private static final double PROMO_PRIOR_DAYS = 5;
    /**
     * Najwyżej tyle razy więcej w promocji. Dawne 4 ucinało mandarynki (×8-10 przy obniżce z 11 zł do 3,5 zł za kg).
     */
    private static final double MAX_PROMO = 10;
    /** Niska cena sprzed tylu dni jeszcze coś mówi o jutrze; po dłuższej ciszy już nie. */
    private static final int LOW_PRICE_DAYS = 3;
    private static final int MIN_REGULAR_DAYS = 7;
    /** Pojedynczy dzień ponad tyle razy większy od typowego w okolicy (zakup firmy, pomyłka na kasie) jest przycinany. */
    private static final double SPIKE = 3;
    private static final int SPIKE_WINDOW = 10;
    private static final int SPIKE_MIN_DAYS = 5;
    /** Rzadko kupowany rodzaj nie ma tylu dni w okolicy: typowy dzień liczy się wtedy ze wszystkich ostatnich tygodni. */
    private static final int SPIKE_FEW_DAYS = 3;

    /**
     * Rodzaj (id) w kilogramach i w sztukach to dwie osobne prognozy. Opakowania o znanej wadze (borówka 125 g i 250 g)
     * są przeliczone na kilogramy, więc sztuki zostają tylko tam, gdzie wagi nie ma (sałata, pęczek).
     */
    public record Key(String kindId, boolean kilograms) {
    }

    /**
     * Sprzedaż sklepu: {@code department} to wartość całego stoiska w dniach otwarcia, {@code kinds} ilości rodzajów
     * (dni bez sprzedaży nie mają wpisu), {@code promotions} dni promocji rodzajów (po id) z list i gazetek,
     * {@code discounts} dni, w których rodzaj był wyraźnie tańszy niż zwykle ({@link #discountDays}), {@code lifts}
     * mnożniki dni promocji o znanej cenie ({@link PromoLift}).
     */
    public record StoreSales(NavigableMap<LocalDate, Double> department,
            Map<Key, NavigableMap<LocalDate, Double>> kinds, Map<String, Set<LocalDate>> promotions,
            Map<Key, Set<LocalDate>> discounts, Map<Key, Map<LocalDate, Double>> lifts) {

        public StoreSales(NavigableMap<LocalDate, Double> department, Map<Key, NavigableMap<LocalDate, Double>> kinds,
                Map<String, Set<LocalDate>> promotions) {
            this(department, kinds, promotions, Map.of(), Map.of());
        }

        public StoreSales withLifts(Map<Key, Map<LocalDate, Double>> lifts) {
            return new StoreSales(department, kinds, promotions, discounts, lifts);
        }

        double lift(Key key, LocalDate day) {
            return lifts.getOrDefault(key, Map.of()).getOrDefault(day, PROMO_PRIOR);
        }

        NavigableMap<LocalDate, Double> of(Key key) {
            return kinds.getOrDefault(key, Collections.emptyNavigableMap());
        }

        Set<LocalDate> promotionDays(Key key) {
            return promotions.getOrDefault(key.kindId(), Set.of());
        }

        /** Dni promocji z list i gazetek albo z ceny: do historii, w której list jeszcze nie było. */
        boolean discounted(Key key, LocalDate day) {
            return promotionDays(key).contains(day) || discounts.getOrDefault(key, Set.of()).contains(day);
        }
    }

    /**
     * Dni, w których jednostka rodzaju kosztowała najwyżej {@link #DISCOUNT_PRICE} mediany ceny z okolicy (bez tego dnia),
     * czyli najpewniej była w promocji. {@code prices}: cena brutto jednostki rodzaju dzień po dniu.
     */
    public static Set<LocalDate> discountDays(NavigableMap<LocalDate, Double> prices) {
        Set<LocalDate> result = new HashSet<>();
        for (Map.Entry<LocalDate, Double> entry : prices.entrySet()) {
            LocalDate day = entry.getKey();
            double[] around = prices.subMap(day.minusDays(DISCOUNT_WINDOW), true, day.plusDays(DISCOUNT_WINDOW), true)
                    .entrySet().stream().filter(other -> !other.getKey().equals(day))
                    .mapToDouble(Map.Entry::getValue).sorted().toArray();
            if (around.length >= DISCOUNT_MIN_DAYS && entry.getValue() <= DISCOUNT_PRICE * around[around.length / 2]) {
                result.add(day);
            }
        }
        return result;
    }

    /** Skąd wziął się poziom sprzedaży. */
    public enum Basis {
        /** Własna sprzedaż z ostatnich tygodni. */
        RECENT,
        /** Rodzaju teraz nie sprzedajemy, sprzedają go inne sklepy: ich sprzedaż przeliczona na wielkość stoiska. */
        OTHER_STORES,
        /** Rodzaju teraz nie sprzedajemy, ale rok temu o tej porze był. */
        LAST_YEAR
    }

    /**
     * @param days         prognoza na dni, o które pytano
     * @param dailyNow     średnia dzienna sprzedaż teraz (zwykły dzień bez promocji)
     * @param seasonFactor ile razy zwykła sprzedaż w prognozowanych dniach różni się od obecnej
     * @param promoFactor  mnożnik promocji, 1 = w prognozowanych dniach jej nie ma
     * @param deviation    odchylenie standardowe sprzedaży dnia od prognozy
     * @param silentDays   dni otwarcia od ostatniej sprzedaży
     * @param observedDays dni, z których policzono poziom
     * @param yearAgoDays  dni ze sprzedażą rodzaju rok temu (wszystkie sklepy)
     * @param sellingStores ile innych sklepów sprzedaje rodzaj teraz
     */
    public record Forecast(Basis basis, NavigableMap<LocalDate, Double> days, double dailyNow, double seasonFactor,
            double promoFactor, double deviation, int silentDays, int observedDays, int yearAgoDays,
            int sellingStores) {

        public double sum(Collection<LocalDate> of) {
            return of.stream().mapToDouble(day -> days.getOrDefault(day, 0d)).sum();
        }
    }

    private final StoreSales own;
    private final List<StoreSales> others;
    private final LocalDate asOf;
    /** Dni otwarcia z ostatnich tygodni. */
    private final NavigableSet<LocalDate> recent;
    private final double[] departmentWeekday;
    /** Sklepy z wystarczającą historią zeszłego roku. */
    private final List<StoreSales> withHistory = new ArrayList<>();
    private final boolean ownHistory;
    private final LocalDate historyFrom;
    private final LocalDate historyTo;
    /** Liczone dla każdego rodzaju i dnia od nowa trwałyby sekundy. */
    private final Map<LocalDate, Boolean> holidaySeason = new HashMap<>();
    private final Map<StoreSales, Double> yearAgoScale = new IdentityHashMap<>();
    /** Sprzedaż w niedzielę handlową wobec zwykłej niedzieli; 1, gdy sklep nie ma z czego tego policzyć. */
    private final double tradingSunday;

    /**
     * @param asOf       ostatni dzień sprzedaży, który wolno znać (nowszej prognoza nie czyta)
     * @param horizonEnd ostatni dzień, o który będzie pytanie
     */
    public ProduceDemand(StoreSales own, List<StoreSales> others, LocalDate asOf, LocalDate horizonEnd) {
        this(own, others, asOf, horizonEnd, tradingSundayFactor(own.department(), asOf));
    }

    /** @param tradingSunday mnożnik niedzieli handlowej sklepu ({@link #tradingSundayFactor}) z dłuższej sprzedaży */
    public ProduceDemand(StoreSales own, List<StoreSales> others, LocalDate asOf, LocalDate horizonEnd,
            double tradingSunday) {
        this.own = own;
        this.others = List.copyOf(others);
        this.asOf = asOf;
        LocalDate recentFrom = asOf.minusDays(RECENT_DAYS - 1L);
        this.recent = new TreeSet<>(own.department().subMap(recentFrom, true, asOf, true).keySet());
        this.departmentWeekday = weekdayShares(recent, own.department());
        this.historyFrom = ProduceSeason.yearAgo(recentFrom);
        this.historyTo = ProduceSeason.yearAgo(horizonEnd);
        long length = historyTo.toEpochDay() - historyFrom.toEpochDay() + 1;
        this.ownHistory = hasHistory(own, length);
        if (ownHistory) {
            withHistory.add(own);
        }
        this.others.stream().filter(store -> hasHistory(store, length))
                .forEach(withHistory::add);
        withHistory.forEach(store -> yearAgoScale.put(store, yearAgo(store.department()).values().stream()
                .mapToDouble(Double::doubleValue).average().orElse(0)));
        this.tradingSunday = tradingSunday;
    }

    /**
     * Mediana z niedziel handlowych z ostatniego roku: stoisko tego dnia wobec średniej ze zwykłych niedziel z
     * {@link #TRADING_SUNDAY_WEEKS} tygodni przed i po. Sklep zamknięty w zwykłe niedziele nie ma porównania i dostaje 1.
     */
    public static double tradingSundayFactor(NavigableMap<LocalDate, Double> department, LocalDate asOf) {
        List<Double> ratios = new ArrayList<>();
        for (Map.Entry<LocalDate, Double> entry : department.subMap(asOf.minusDays(TRADING_SUNDAY_DAYS), true, asOf, true)
                .entrySet()) {
            if (!ScheduleCalendar.isTradingSunday(entry.getKey())) {
                continue;
            }
            double sum = 0;
            int count = 0;
            for (int week = -TRADING_SUNDAY_WEEKS; week <= TRADING_SUNDAY_WEEKS; week++) {
                LocalDate other = entry.getKey().plusWeeks(week);
                Double sold = department.get(other);
                if (week != 0 && sold != null && !other.isAfter(asOf) && !ScheduleCalendar.isTradingSunday(other)) {
                    sum += sold;
                    count++;
                }
            }
            if (count > 0 && sum > 0) {
                ratios.add(entry.getValue() * count / sum);
            }
        }
        if (ratios.size() < MIN_TRADING_SUNDAYS) {
            return 1;
        }
        Collections.sort(ratios);
        int middle = ratios.size() / 2;
        double median = ratios.size() % 2 == 1 ? ratios.get(middle) : (ratios.get(middle - 1) + ratios.get(middle)) / 2;
        return Math.clamp(median, MIN_SHAPE, 1 / MIN_SHAPE);
    }

    /** Mnożnik dnia poza dniem tygodnia: niedziela handlowa sprzedaje inaczej niż zwykła. */
    private double dayFactor(LocalDate day) {
        return ScheduleCalendar.isTradingSunday(day) ? tradingSunday : 1;
    }

    private boolean hasHistory(StoreSales store, long length) {
        return length > 0 && yearAgo(store.department()).size() >= HISTORY_COVERAGE * length;
    }

    /** Część sprzedaży z okresu rok temu, odpowiadającego ostatnim tygodniom i prognozie. */
    private NavigableMap<LocalDate, Double> yearAgo(NavigableMap<LocalDate, Double> sales) {
        return sales.subMap(historyFrom, true, historyTo, true);
    }

    /**
     * Prognoza rodzaju na dni {@code days}, albo {@code null}, gdy nie ma z czego jej policzyć.
     *
     * @param monthDemand popyt w miesiącach z kalendarza sezonowości albo {@code null}
     */
    public Forecast forecast(Key key, int[] monthDemand, List<LocalDate> days) {
        if (recent.isEmpty() || days.isEmpty()) {
            return null;
        }
        Set<LocalDate> promoDays = own.promotionDays(key);
        // Dni promocji do poziomu: z list i gazetek, a w przeszłości także z ceny (listy nie każdy sklep wgrywa).
        Set<LocalDate> pastPromo = new HashSet<>(promoDays);
        recent.stream().filter(day -> own.discounted(key, day)).forEach(pastPromo::add);
        NavigableMap<LocalDate, Double> sales = withoutSpikes(own.of(key), pastPromo);
        NavigableSet<LocalDate> observed = observed(sales);
        NavigableSet<LocalDate> regular = new TreeSet<>(observed);
        regular.removeAll(pastPromo);
        double[] weekday = weekday(sales, regular);
        int yearAgoDays = withHistory.stream().mapToInt(store -> yearAgo(store.of(key)).size()).sum();
        Shape shape = new Shape(key, weekday, ProduceSeason.isComplete(monthDemand) ? monthDemand : null, yearAgoDays,
                days);
        int sellingStores = (int) others.stream().filter(store -> recentShare(store, key) > 0).count();
        int silentDays = silentDays(sales);

        double level;
        double deviation = 0;
        double correction = 1;
        double lowPrice = 0;
        Basis basis;
        if (silentDays < ACTIVE_DAYS) {
            basis = Basis.RECENT;
            NavigableSet<LocalDate> used = regular.size() >= MIN_REGULAR_DAYS ? regular : observed;
            Map<LocalDate, Double> expected = new HashMap<>();
            for (LocalDate day : used) {
                expected.put(day, dayShare(weekday, day) * shape.of(day) * dayFactor(day)
                        * (pastPromo.contains(day) ? own.lift(key, day) : 1));
            }
            Map<LocalDate, Double> everyDay = new HashMap<>();
            for (LocalDate day : recent) {
                if (used == regular && pastPromo.contains(day)) {
                    continue;
                }
                everyDay.put(day, dayShare(weekday, day) * shape.of(day) * dayFactor(day)
                        * (pastPromo.contains(day) ? own.lift(key, day) : 1));
            }
            level = level(sales, expected, level(sales, everyDay, 0, 0), FULL_RANGE_DAYS);
            deviation = deviation(sales, expected, level);
            correction = promoCorrection(key, sales, observed, pastPromo, weekday, shape, level);
            lowPrice = lowPriceLift(key, observed);
        } else if (sellingStores > 0) {
            basis = Basis.OTHER_STORES;
            level = others.stream().mapToDouble(store -> recentShare(store, key)).filter(share -> share > 0).average()
                    .orElse(0) * recentDepartment(own) / average(tail(ACTIVE_DAYS), shape::of);
        } else {
            basis = Basis.LAST_YEAR;
            level = lastYearDaily(key, weekday, days) / average(days, shape::of);
        }
        if (!(level > 0)) {
            return null;
        }

        NavigableMap<LocalDate, Double> forecast = new TreeMap<>();
        List<Double> promo = new ArrayList<>();
        for (LocalDate day : days) {
            double lift = promoDays.contains(day) ? own.lift(key, day) : lowPrice;
            if (lift > 0) {
                lift = Math.clamp(lift * correction, 1, MAX_PROMO);
                promo.add(lift);
            } else {
                lift = 1;
            }
            forecast.put(day, level * dayShare(weekday, day) * shape.of(day) * dayFactor(day) * lift);
        }
        double lately = average(tail(ACTIVE_DAYS), shape::of);
        return new Forecast(basis, forecast, basis == Basis.RECENT ? level * lately : 0,
                average(days, shape::of) / lately,
                promo.stream().mapToDouble(Double::doubleValue).average().orElse(1), deviation, silentDays, observed.size(),
                yearAgoDays, sellingStores);
    }

    /**
     * Wydania wewnętrzne (głównie surowce dla kuchni) z ostatnich tygodni na dzień otwarcia. Idą nierówno, raz dziennie
     * albo co kilka dni, więc liczy się tylko średnia, bez dnia tygodnia i sezonu.
     */
    public double dailyUse(NavigableMap<LocalDate, Double> used) {
        double sum = 0;
        double weights = 0;
        for (LocalDate day : recent) {
            double weight = recency(day);
            sum += weight * used.getOrDefault(day, 0d);
            weights += weight;
        }
        return weights > 0 ? Math.max(sum / weights, 0) : 0;
    }

    /**
     * Ostatnia sprzedaż z dniami przyciętymi do {@link #SPIKE} × mediana dni ze sprzedażą w okolicy. Okolica, a nie całe
     * okno, bo na początku sezonu sprzedaż w kilka tygodni rośnie kilka razy. Dni promocji zostają.
     */
    private NavigableMap<LocalDate, Double> withoutSpikes(NavigableMap<LocalDate, Double> sales,
            Set<LocalDate> promoDays) {
        NavigableMap<LocalDate, Double> result = new TreeMap<>();
        double[] all = recent.stream().filter(day -> !promoDays.contains(day))
                .mapToDouble(day -> sales.getOrDefault(day, 0d)).filter(quantity -> quantity > 0).sorted().toArray();
        double usual = all.length >= SPIKE_FEW_DAYS ? all[(all.length - 1) / 2] : 0;
        for (LocalDate day : recent) {
            double quantity = sales.getOrDefault(day, 0d);
            if (quantity <= 0) {
                continue;
            }
            double[] around = sales.subMap(day.minusDays(SPIKE_WINDOW), true, min(day.plusDays(SPIKE_WINDOW), asOf), true)
                    .entrySet().stream().filter(entry -> !promoDays.contains(entry.getKey()))
                    .mapToDouble(Map.Entry::getValue).sorted().toArray();
            double typical = around.length >= SPIKE_MIN_DAYS ? around[around.length / 2] : usual;
            boolean capped = typical > 0 && !promoDays.contains(day);
            result.put(day, capped ? Math.min(quantity, typical * SPIKE) : quantity);
        }
        return result;
    }

    private static LocalDate min(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }

    /**
     * Dni, z których liczymy popyt: bez dni sprzed powrotu do oferty i bez dni, w których rodzaju najpewniej zabrakło.
     * O braku świadczy zero przy rodzaju sprzedawanym codziennie, a przy sprzedawanym często dopiero zero dwa dni z
     * rzędu.
     */
    private NavigableSet<LocalDate> observed(NavigableMap<LocalDate, Double> sales) {
        List<LocalDate> open = new ArrayList<>(recent);
        int start = 0;
        int zeros = 0;
        for (int i = 0; i < open.size(); i++) {
            if (!sold(sales, open.get(i))) {
                zeros++;
                continue;
            }
            if (zeros >= RETURN_GAP && sellingShare(sales, open.subList(i, open.size())) >= FREQUENT_SELLER) {
                start = i;
            }
            zeros = 0;
        }
        List<LocalDate> window = open.subList(start, open.size());
        double share = sellingShare(sales, window);
        NavigableSet<LocalDate> observed = new TreeSet<>();
        int silence = 0;
        for (int i = 0; i < window.size(); i++) {
            silence = sold(sales, window.get(i)) ? 0 : silence + 1;
            boolean missing = silence > 0 && silence <= MAX_MISSING_DAYS && (share >= DAILY_SELLER || (share >= FREQUENT_SELLER
                    && ((i > 0 && !sold(sales, window.get(i - 1)))
                            || (i + 1 < window.size() && !sold(sales, window.get(i + 1))))));
            if (!missing) {
                observed.add(window.get(i));
            }
        }
        return observed;
    }

    /** Część dni ze sprzedażą, bez ciszy na końcu: ta nie zmienia tego, jak często rodzaj się sprzedawał. */
    private static double sellingShare(NavigableMap<LocalDate, Double> sales, List<LocalDate> days) {
        int end = days.size();
        while (end > 0 && !sold(sales, days.get(end - 1))) {
            end--;
        }
        return end == 0 ? 0 : (double) days.subList(0, end).stream().filter(day -> sold(sales, day)).count() / end;
    }

    private static boolean sold(NavigableMap<LocalDate, Double> sales, LocalDate day) {
        return sales.getOrDefault(day, 0d) > 0;
    }

    private int silentDays(NavigableMap<LocalDate, Double> sales) {
        int silent = 0;
        for (LocalDate day : recent.descendingSet()) {
            if (sold(sales, day)) {
                return silent;
            }
            silent++;
        }
        return Math.max(silent, ACTIVE_DAYS);
    }

    /**
     * Średnia ważona sprzedaży wobec oczekiwanej przy poziomie 1, z dołożonymi {@code priorDays} dniami o poziomie
     * {@code prior}.
     */
    private double level(NavigableMap<LocalDate, Double> sales, Map<LocalDate, Double> expected, double prior,
            double priorDays) {
        double sum = prior * priorDays;
        double weights = priorDays;
        for (Map.Entry<LocalDate, Double> entry : expected.entrySet()) {
            double weight = recency(entry.getKey());
            sum += weight * sales.getOrDefault(entry.getKey(), 0d);
            weights += weight * entry.getValue();
        }
        return weights > 0 ? sum / weights : 0;
    }

    private double deviation(NavigableMap<LocalDate, Double> sales, Map<LocalDate, Double> expected, double level) {
        double sum = 0;
        double weights = 0;
        for (Map.Entry<LocalDate, Double> entry : expected.entrySet()) {
            double weight = recency(entry.getKey());
            double error = sales.getOrDefault(entry.getKey(), 0d) - level * entry.getValue();
            sum += weight * error * error;
            weights += weight;
        }
        return weights > 0 ? Math.sqrt(sum / weights) : 0;
    }

    /**
     * Ile razy lepiej, niż wynika z ceny ({@link StoreSales#lift}), rodzaj sprzedawał się w tym sklepie w promocjach z
     * ostatnich tygodni; świeże dni ważą więcej, więc trwająca promocja szybko poprawia prognozę. Mandarynki i
     * pieczarki reagują na cenę mocniej niż przeciętny towar.
     */
    private double promoCorrection(Key key, NavigableMap<LocalDate, Double> sales, Set<LocalDate> observed,
            Set<LocalDate> promoDays, double[] weekday, Shape shape, double level) {
        if (level <= 0) {
            return 1;
        }
        double sold = PROMO_PRIOR_DAYS;
        double expected = PROMO_PRIOR_DAYS;
        for (LocalDate day : observed) {
            if (promoDays.contains(day)) {
                double weight = recency(day);
                sold += weight * sales.getOrDefault(day, 0d) / level;
                expected += weight * dayShare(weekday, day) * shape.of(day) * dayFactor(day) * own.lift(key, day);
            }
        }
        return sold / expected;
    }

    /**
     * Mnożnik ostatniego dnia sprzedaży, gdy rodzaj był wtedy dużo tańszy niż zwykle, a nie tłumaczy tego żadna lista ani
     * gazetka; 0 = ceny takiej nie ma. O końcu takiej ceny nikt nie uprzedza i zwykle trwa ona tygodniami. Ziemniaki luzem
     * we wrześniu 2026 potaniały z 4 zł na 1-1,50 zł i schodziło ich 5-10 razy więcej, a prognoza przez trzy tygodnie (aż
     * nowa cena stała się zwykłą) codziennie zakładała, że jutro wróci stara. Znana promocja kończy się w swoim dniu.
     */
    private double lowPriceLift(Key key, NavigableSet<LocalDate> observed) {
        LocalDate last = observed.isEmpty() ? null : observed.last();
        return last != null && !last.isBefore(asOf.minusDays(LOW_PRICE_DAYS))
                && own.discounted(key, last) && !own.promotionDays(key).contains(last) ? own.lift(key, last) : 0;
    }

    private double recency(LocalDate day) {
        return Math.pow(0.5, (asOf.toEpochDay() - day.toEpochDay()) / HALF_LIFE);
    }

    private double[] weekday(NavigableMap<LocalDate, Double> sales, NavigableSet<LocalDate> days) {
        double[] shares = weekdayShares(days, sales);
        long selling = days.stream().filter(day -> sold(sales, day)).count();
        double trust = selling / (selling + WEEKDAY_PRIOR_DAYS);
        double[] result = new double[shares.length];
        for (int i = 0; i < result.length; i++) {
            result[i] = trust * shares[i] + (1 - trust) * departmentWeekday[i];
        }
        return result;
    }

    /** Sprzedaż dnia tygodnia wobec średniego dnia; dzień tygodnia bez danych ma 1. */
    private static double[] weekdayShares(Set<LocalDate> days, NavigableMap<LocalDate, Double> sales) {
        double[] sums = new double[DayOfWeek.values().length];
        int[] counts = new int[sums.length];
        for (LocalDate day : days) {
            // W dni przy świętach kupuje się pod święto, a w niedzielę handlową mniej: zepsułyby zwykły tydzień.
            if (!ProduceSeason.isHolidaySeason(day) && !ScheduleCalendar.isTradingSunday(day)) {
                sums[index(day)] += Math.max(sales.getOrDefault(day, 0d), 0);
                counts[index(day)]++;
            }
        }
        double[] shares = new double[sums.length];
        double mean = 0;
        int known = 0;
        for (int i = 0; i < sums.length; i++) {
            if (counts[i] > 0) {
                shares[i] = sums[i] / counts[i];
                mean += shares[i];
                known++;
            }
        }
        mean = known > 0 ? mean / known : 0;
        for (int i = 0; i < sums.length; i++) {
            shares[i] = counts[i] > 0 && mean > 0 ? shares[i] / mean : 1;
        }
        return shares;
    }

    /**
     * Dzień tygodnia wobec średniego dnia. W ostatnich dniach przed Wigilią i Wielkanocą go nie ma: kupuje się pod święto,
     * a poniedziałek 21.12.2026, liczony jak zwykły słaby poniedziałek, wychodził o jedną czwartą za mały.
     * Niedziela handlowa zostaje niedzielą, bo jej mnożnik jest liczony wobec zwykłej niedzieli.
     */
    private static double dayShare(double[] weekday, LocalDate day) {
        return ProduceSeason.isFeastEve(day) && !ScheduleCalendar.isTradingSunday(day) ? 1 : weekday[index(day)];
    }

    private static int index(LocalDate day) {
        return day.getDayOfWeek().ordinal();
    }

    /** Ostatnia sprzedaż rodzaju na złotówkę stoiska sklepu, żeby sklepy różnej wielkości dało się porównać. */
    private double recentShare(StoreSales store, Key key) {
        LocalDate from = asOf.minusDays(ACTIVE_DAYS - 1L);
        double department = sum(store.department().subMap(from, true, asOf, true).values());
        double sold = sum(store.of(key).subMap(from, true, asOf, true).values());
        return department > 0 ? Math.max(sold, 0) / department : 0;
    }

    private double recentDepartment(StoreSales store) {
        return store.department().subMap(asOf.minusDays(ACTIVE_DAYS - 1L), true, asOf, true).values().stream()
                .mapToDouble(Double::doubleValue).average().orElse(0);
    }

    /** Średni dzień rodzaju rok temu wokół tych samych dni, powiększony o zmianę sprzedaży całego stoiska. */
    private double lastYearDaily(Key key, double[] weekday, List<LocalDate> days) {
        if (!ownHistory) {
            return 0;
        }
        double sold = average(days, day -> {
            double[] window = window(own, key, ProduceSeason.yearAgo(day), weekday);
            return window[1] > 0 ? window[0] / window[1] : 0;
        });
        double before = recent.stream().map(ProduceSeason::yearAgo).filter(own.department()::containsKey)
                .mapToDouble(own.department()::get).average().orElse(0);
        double now = recent.stream().mapToDouble(own.department()::get).average().orElse(0);
        return before > 0 ? sold * now / before : sold;
    }

    private boolean isHolidaySeason(LocalDate day) {
        return holidaySeason.computeIfAbsent(day, ProduceSeason::isHolidaySeason);
    }

    /**
     * Sprzedaż i liczba dni (w przeliczeniu na średni dzień tygodnia) wokół dnia {@code center} rok temu. Dzień promocji
     * liczy się jak zwykły udział rodzaju w stoisku tego dnia ({@link #regularShare}), żeby zeszłoroczna gazetka nie
     * udawała sezonu, a święta zostały: stoisko przed Wigilią sprzedaje więcej wszystkiego. Niedziela handlowa nie liczy
     * się wcale, bo ma własny mnożnik.
     */
    private double[] window(StoreSales store, Key key, LocalDate center, double[] weekday) {
        NavigableMap<LocalDate, Double> sales = store.of(key);
        boolean holiday = isHolidaySeason(center);
        int radius = holiday ? HOLIDAY_SMOOTHING : SMOOTHING;
        double sold = 0;
        double length = 0;
        double regular = Double.NaN;
        for (int offset = -radius; offset <= radius; offset++) {
            LocalDate day = center.plusDays(offset);
            // Dzień bez sprzedaży całego stoiska jest zamknięty albo bez danych; świąteczne nie psują zwykłych.
            if (!day.isBefore(recent.first()) || !store.department().containsKey(day)
                    || (!holiday && isHolidaySeason(day)) || ScheduleCalendar.isTradingSunday(day)) {
                continue;
            }
            double weight = radius + 1 - Math.abs(offset);
            double quantity = Math.max(sales.getOrDefault(day, 0d), 0);
            if (store.discounted(key, day)) {
                if (Double.isNaN(regular)) {
                    regular = regularShare(store, key, center);
                }
                quantity = regular >= 0 ? regular * store.department().get(day) : quantity / PROMO_PRIOR;
            }
            sold += weight * quantity;
            length += weight * dayShare(weekday, day);
        }
        return new double[] {sold, length};
    }

    /**
     * Udział rodzaju w wartości stoiska w dniach bez promocji wokół {@code center} (bez niedziel handlowych); −1, gdy
     * takich dni jest za mało.
     */
    private double regularShare(StoreSales store, Key key, LocalDate center) {
        NavigableMap<LocalDate, Double> sales = store.of(key);
        double sold = 0;
        double department = 0;
        int days = 0;
        for (Map.Entry<LocalDate, Double> entry : store.department()
                .subMap(center.minusDays(REGULAR_SHARE_WINDOW), true, center.plusDays(REGULAR_SHARE_WINDOW), true)
                .entrySet()) {
            LocalDate day = entry.getKey();
            if (!day.isBefore(recent.first()) || store.discounted(key, day) || ScheduleCalendar.isTradingSunday(day)) {
                continue;
            }
            sold += Math.max(sales.getOrDefault(day, 0d), 0);
            department += entry.getValue();
            days++;
        }
        return days >= REGULAR_SHARE_MIN_DAYS && department > 0 ? sold / department : -1;
    }

    private static double sum(Collection<Double> values) {
        return values.stream().mapToDouble(Double::doubleValue).sum();
    }

    private static double average(Collection<LocalDate> days, ToDoubleFunction<LocalDate> value) {
        return days.stream().mapToDouble(value).average().orElse(1);
    }

    private List<LocalDate> tail(int count) {
        return recent.descendingSet().stream().limit(count).toList();
    }

    /** Kształt sezonu rodzaju: zwykła sprzedaż dnia wobec średniej z ostatnich tygodni, bez wpływu dnia tygodnia. */
    private final class Shape {

        private final Key key;
        private final double[] weekday;
        private final int[] monthDemand;
        /** Ile wierzymy zeszłemu rokowi (0-1), reszta to kalendarz. */
        private final double trust;
        private final double historyFloor;
        private final double historyBase;
        private final double calendarBase;
        private final Map<LocalDate, Double> cache = new HashMap<>();

        Shape(Key key, double[] weekday, int[] monthDemand, int yearAgoDays, List<LocalDate> days) {
            this.key = key;
            this.weekday = weekday;
            this.monthDemand = monthDemand;
            double[] target = days.stream().mapToDouble(this::history).filter(value -> value >= 0).toArray();
            double top = Math.max(Arrays.stream(target).max().orElse(0),
                    recent.stream().mapToDouble(this::history).max().orElse(0));
            boolean known = top > 0 && target.length == days.size();
            this.trust = known ? yearAgoDays / (yearAgoDays + HISTORY_PRIOR_DAYS) : 0;
            this.historyFloor = Math.max(top, 0) * HISTORY_FLOOR;
            this.historyBase = weightedRecent(day -> Math.max(history(day), 0)) + historyFloor;
            this.calendarBase = monthDemand == null ? 1
                    : weightedRecent(day -> ProduceSeason.demand(monthDemand, day)) + CALENDAR_FLOOR;
        }

        double of(LocalDate day) {
            Double known = cache.get(day);
            if (known == null) {
                known = compute(day);
                cache.put(day, known);
            }
            return known;
        }

        private double compute(LocalDate day) {
            double calendar = monthDemand == null ? 0 : CALENDAR_POWER
                    * Math.log((ProduceSeason.demand(monthDemand, day) + CALENDAR_FLOOR) / calendarBase);
            double value = trust > 0 ? history(day) : -1;
            double shape = value < 0 ? calendar
                    : trust * Math.log((value + historyFloor) / historyBase) + (1 - trust) * calendar;
            double power = ProduceSeason.isFeastSeason(day) ? 1 : SEASON_POWER;
            return Math.clamp(Math.exp(power * shape), MIN_SHAPE, MAX_SHAPE);
        }

        private double weightedRecent(ToDoubleFunction<LocalDate> value) {
            double sum = 0;
            double weights = 0;
            for (LocalDate day : recent) {
                double weight = recency(day);
                sum += weight * value.applyAsDouble(day);
                weights += weight;
            }
            return sum / weights;
        }

        /**
         * Sprzedaż wokół odpowiednika dnia rok temu ze wszystkich sklepów z historią, każdy wobec wielkości swojego
         * stoiska; −1 = brak danych.
         */
        private double history(LocalDate day) {
            LocalDate center = ProduceSeason.yearAgo(day);
            double sold = 0;
            double weights = 0;
            for (StoreSales store : withHistory) {
                double[] window = window(store, key, center, weekday);
                double scale = yearAgoScale.get(store);
                if (window[1] > 0 && scale > 0) {
                    double weight = store == own ? OWN_STORE_WEIGHT : 1;
                    sold += weight * window[0] / window[1] / scale;
                    weights += weight;
                }
            }
            return weights > 0 ? sold / weights : -1;
        }
    }
}
