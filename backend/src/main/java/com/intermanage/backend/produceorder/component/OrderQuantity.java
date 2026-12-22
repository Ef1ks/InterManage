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
 * ({@link #buffer}) jest tym mniejszy, im więcej rodzaju się wyrzuca. Towar trwały ({@link #DURABLE_DAYS} dni i więcej)
 * dostaje zapas {@link #DURABLE_BUFFER} razy większy: braki są gorsze od nadmiaru, a nadmiar takiego towaru nie psuje się
 * do następnej dostawy, tylko zmniejsza następne zamówienie.</li>
 * </ul>
 */
public final class OrderQuantity {

    /** Straty (część towaru, który zszedł ze stanu), powyżej których zamawiamy mniej. */
    public static final double ACCEPTED_LOSS = 0.05;

    private static final double MAX_SHRINKAGE = 0.02;
    private static final double LOSS_CUT = 0.5;
    private static final double MAX_LOSS_CUT = 0.15;

    /** Tyle dni sprzedaży leży zwykle na stoisku, więc tyle dni zbierają się na jedną sprzedaną sztukę straty. */
    private static final double STOCK_DAYS = 5;
    /** Część nadmiaru, która przepada do następnej dostawy nawet przy towarze bez strat. */
    private static final double MIN_WASTE_RISK = 0.005;
    /** Pusta półka kosztuje więcej niż marża z jednego towaru: klient idzie z całym koszykiem gdzie indziej. */
    private static final double MISSING_COST = 4;
    private static final double MIN_MARGIN = 0.1;
    private static final double MAX_BUFFER = 2.5;
    private static final double WHOLE_KILOGRAMS_FROM = 10;
    /** Trwałość z kalendarza, od której towar jest trwały. */
    public static final int DURABLE_DAYS = 10;
    /**
     * Ustalenie użytkownika 21.12.2026. W symulacji 06713 i 10023 (10-12.2026) braki spadły o jedną piątą przy stratach
     * prawie bez zmian.
     */
    private static final double DURABLE_BUFFER = 2;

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
     * Zapas bezpieczeństwa: ile doliczyć, żeby brak towaru i wyrzucony nadmiar kosztowały razem najmniej. Ryzyko
     * wyrzucenia bierze się z prawdziwych strat rodzaju, nie z szacowanej trwałości.
     *
     * @param deviation  odchylenie standardowe jednego dnia
     * @param days       dni do następnej dostawy
     * @param unitMargin marża netto na jednostce, {@code unitCost} jej zakup
     * @param lossShare  straty / (sprzedaż, wydania i straty), 0-1
     * @param shelfLife  trwałość rodzaju w dniach z kalendarza, {@code null} = nieznana (jak psujący się)
     */
    public static double buffer(double deviation, int days, double unitMargin, double unitCost, double lossShare,
            Integer shelfLife) {
        double missing = Math.max(unitMargin, MIN_MARGIN * unitCost) * MISSING_COST;
        double wasted = unitCost * Math.clamp(lossShare * days / STOCK_DAYS, MIN_WASTE_RISK, 1);
        double service = missing + wasted > 0 ? missing / (missing + wasted) : 0.5;
        // Przybliżenie kwantyla rozkładu normalnego (Tukey).
        double quantile = 4.91 * (Math.pow(service, 0.14) - Math.pow(1 - service, 0.14));
        // Jeden dzień więcej: stan przy dostawie też jest prognozą.
        double durable = shelfLife != null && shelfLife >= DURABLE_DAYS ? DURABLE_BUFFER : 1;
        return durable * Math.clamp(quantile, 0, MAX_BUFFER) * deviation * Math.sqrt(days + 1);
    }

    /** Sztuki i od 10 kg kilogramy całe, mniejsza waga do 0,1 kg. Bez zaokrąglania do opakowania. */
    public static BigDecimal round(double quantity, boolean kilograms) {
        double value = Math.max(quantity, 0);
        int scale = kilograms && value < WHOLE_KILOGRAMS_FROM ? 1 : 0;
        return BigDecimal.valueOf(value).setScale(scale, RoundingMode.HALF_UP);
    }
}
