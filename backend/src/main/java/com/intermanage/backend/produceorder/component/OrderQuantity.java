package com.intermanage.backend.produceorder.component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Ile zamówić przy znanej prognozie. Najważniejsze są mniejsze straty:
 * <ul>
 * <li>Do {@link #ACCEPTED_LOSS} strat zamawiamy tyle, ile się sprzeda, i najwyżej {@link #MAX_SHRINKAGE} na ubytek.</li>
 * <li>Przy większych stratach zamawiamy mniej, niż wynosi prognoza ({@link #lossFactor}). Nie kręci to sprzedażą w dół:
 * dopóki towar jest wyrzucany, nie brakuje go na półce, a gdy straty spadną, cięcie znika samo.</li>
 * <li>Bez stanów nie ma zapasu bezpieczeństwa, bo nie wiadomo, ile z niego zostało: doliczany do każdego zamówienia
 * rósłby w magazynie bez końca. Ze stanami nie ma cięcia za straty, bo to, co zostało, i tak się odejmuje, a zapas
 * ({@link #buffer}) jest taki, żeby brak towaru i wyrzucony nadmiar kosztowały razem najmniej.</li>
 * </ul>
 */
public final class OrderQuantity {

    /** Straty (część towaru, który zszedł ze stanu), powyżej których zamawiamy mniej. */
    public static final double ACCEPTED_LOSS = 0.05;

    private static final double MAX_SHRINKAGE = 0.02;
    private static final double LOSS_CUT = 0.5;
    private static final double MAX_LOSS_CUT = 0.15;

    private static final double WHOLE_KILOGRAMS_FROM = 10;

    /**
     * Ile złotych strat jest warta złotówka utraconej sprzedaży (obie w cenie zakupu). Jedyne pokrętło zapasu: im większe,
     * tym mniej braków i więcej strat. 0,7 to ustalenie użytkownika z 23.12.2026: w symulacji pięciu sklepów straty o jedną
     * trzecią mniejsze niż w sklepach, a braki o 1 p.p. większe (tabela w {@code docs/moduly/zamowienie-warzyw.md}).
     */
    private static final double MISSING_VALUE = 0.7;
    /**
     * Część leżącego towaru, która psuje się w jeden dzień, to {@code DAILY_WASTE / trwałość}: z protokołów PL i stanów
     * pięciu sklepów maliny ok. 8%, pomidory 2%, jabłka 0,7%.
     */
    private static final double DAILY_WASTE = 0.1;
    private static final double MIN_DAILY_WASTE = 0.005;
    private static final double MAX_DAILY_WASTE = 0.08;
    private static final int UNKNOWN_SHELF_LIFE = 5;
    /** Pomyłka prognozy: wahania pojedynczych dni i do tego wspólna pomyłka całego okresu, ok. 38% prognozy. */
    private static final double DAY_ERROR = 1.1;
    private static final double COMMON_ERROR = 0.145;
    /**
     * Odchylenie jest ze zwykłych dni, a przy prognozie kilka razy większej (święta, promocja) pomyłka też jest większa.
     * Najwyżej tyle razy.
     */
    private static final double MAX_GROWTH = 6;
    /**
     * Prawdziwy rozkład pomyłek prognozy (listopad i grudzień 2026, pięć sklepów) w odchyleniach: z prawdopodobieństwem
     * {@code SERVICE[i]} sprzedaż nie przekroczy prognozy o więcej niż {@code ERRORS[i]}. Duże pomyłki w górę zdarzają się
     * o wiele częściej niż w rozkładzie normalnym.
     */
    private static final double[] SERVICE = {0.3, 0.5, 0.7, 0.8, 0.9, 0.95, 0.98, 0.99, 0.995};
    private static final double[] ERRORS = {-0.55, -0.2, 0.3, 0.65, 1.3, 1.9, 2.8, 3.6, 4.6};

    private OrderQuantity() {
    }

    /** Mnożnik prognozy ze strat ({@code lossShare} = straty / (sprzedaż, wydania i straty), 0-1). */
    public static double lossFactor(double lossShare) {
        if (lossShare <= ACCEPTED_LOSS) {
            return 1 / (1 - Math.clamp(lossShare, 0, MAX_SHRINKAGE));
        }
        return 1 - Math.min((lossShare - ACCEPTED_LOSS) * LOSS_CUT, MAX_LOSS_CUT);
    }

    /**
     * Zapas bezpieczeństwa. Dokładamy, dopóki następna sztuka częściej się sprzeda, niż zepsuje: szansa, że sprzedaż
     * przekroczy zamówienie, razy {@link #MISSING_VALUE} ma być równa części towaru, która zepsuje się do następnej
     * dostawy. Dlatego towar trwały dostaje duży zapas, a maliny mały. Własna marża i własne straty rodzaju nie wchodzą do
     * wzoru, bo w symulacji dawały więcej strat przy tych samych brakach.
     *
     * @param deviation odchylenie standardowe jednego zwykłego dnia
     * @param days      dni do następnej dostawy
     * @param shelfLife trwałość rodzaju w dniach z kalendarza, {@code null} = nieznana ({@link #UNKNOWN_SHELF_LIFE})
     * @param expected  prognoza na wszystkie {@code days}
     * @param dailyNow  średnia dzienna sprzedaż teraz, bez promocji
     */
    public static double buffer(double deviation, int days, Integer shelfLife, double expected, double dailyNow) {
        if (expected <= 0) {
            return 0;
        }
        int life = shelfLife == null ? UNKNOWN_SHELF_LIFE : Math.max(shelfLife, 1);
        double wasted = Math.clamp(DAILY_WASTE / life, MIN_DAILY_WASTE, MAX_DAILY_WASTE) * days;
        double daily = expected / days;
        // Jeden dzień więcej: stan przy dostawie też jest prognozą.
        int predicted = days + 1;
        double growth = dailyNow > 0 ? Math.clamp(daily / dailyNow, 1, MAX_GROWTH) : 1;
        double error = Math.sqrt(DAY_ERROR * deviation * deviation * predicted * growth
                + COMMON_ERROR * Math.pow(daily * predicted, 2));
        return Math.max(forecastError(MISSING_VALUE / (MISSING_VALUE + wasted)) * error, 0);
    }

    /** Pomyłka, której sprzedaż nie przekroczy z prawdopodobieństwem {@code service}, między punktami po prostej. */
    private static double forecastError(double service) {
        int next = 1;
        while (next < SERVICE.length - 1 && service > SERVICE[next]) {
            next++;
        }
        double share = Math.clamp((service - SERVICE[next - 1]) / (SERVICE[next] - SERVICE[next - 1]), 0, 1);
        return ERRORS[next - 1] + share * (ERRORS[next] - ERRORS[next - 1]);
    }

    /** Sztuki i od 10 kg kilogramy całe, mniejsza waga do 0,1 kg. Bez zaokrąglania do opakowania. */
    public static BigDecimal round(double quantity, boolean kilograms) {
        double value = Math.max(quantity, 0);
        int scale = kilograms && value < WHOLE_KILOGRAMS_FROM ? 1 : 0;
        return BigDecimal.valueOf(value).setScale(scale, RoundingMode.HALF_UP);
    }
}
