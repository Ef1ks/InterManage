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
 * rósłby w magazynie bez końca. Ze stanami zapas zależy od tego, co kosztuje więcej: brak towaru (utracona marża) czy
 * nadmiar (wyrzucony zakup).</li>
 * </ul>
 */
public final class OrderQuantity {

    /** Straty (część towaru, który zszedł ze stanu), powyżej których zamawiamy mniej. */
    public static final double ACCEPTED_LOSS = 0.05;

    private static final double MAX_SHRINKAGE = 0.02;
    private static final double LOSS_CUT = 0.5;
    private static final double MAX_LOSS_CUT = 0.15;

    private static final double MIN_WASTE_RISK = 0.1;
    private static final double MIN_BUFFER = -0.5;
    private static final double MAX_BUFFER = 1.3;
    private static final int DEFAULT_SHELF_LIFE = 5;
    private static final double WHOLE_KILOGRAMS_FROM = 10;

    private OrderQuantity() {
    }

    /** Mnożnik prognozy ze strat ({@code lossShare} = straty / (sprzedaż + straty), 0-1). */
    public static double lossFactor(double lossShare) {
        if (lossShare <= ACCEPTED_LOSS) {
            return 1 / (1 - Math.clamp(lossShare, 0, MAX_SHRINKAGE));
        }
        return 1 - Math.min((lossShare - ACCEPTED_LOSS) * LOSS_CUT, MAX_LOSS_CUT);
    }

    /**
     * Zapas bezpieczeństwa (ujemny przy towarze, który psuje się szybko i ma małą marżę). Przy stratach powyżej
     * {@link #ACCEPTED_LOSS} nigdy dodatni.
     *
     * @param deviation     odchylenie standardowe jednego dnia
     * @param days          dni do następnej dostawy
     * @param unitMargin    marża netto na jednostce, {@code unitCost} jej zakup
     * @param shelfLifeDays ile dni towar wytrzymuje w sklepie, {@code null} = nie wiadomo
     */
    public static double buffer(double deviation, int days, double unitMargin, double unitCost, Integer shelfLifeDays,
            double lossShare) {
        int shelfLife = shelfLifeDays != null && shelfLifeDays > 0 ? shelfLifeDays : DEFAULT_SHELF_LIFE;
        double missing = Math.max(unitMargin, 0);
        double wasted = Math.max(unitCost, 0) * Math.clamp((double) days / shelfLife, MIN_WASTE_RISK, 1);
        double service = missing + wasted > 0 ? missing / (missing + wasted) : 0.5;
        // Przybliżenie kwantyla rozkładu normalnego (Tukey).
        double quantile = 4.91 * (Math.pow(service, 0.14) - Math.pow(1 - service, 0.14));
        double most = lossShare > ACCEPTED_LOSS ? 0 : MAX_BUFFER;
        return Math.clamp(quantile, MIN_BUFFER, most) * deviation * Math.sqrt(days);
    }

    /** Sztuki i od 10 kg kilogramy całe, mniejsza waga do 0,1 kg. Bez zaokrąglania do opakowania. */
    public static BigDecimal round(double quantity, boolean kilograms) {
        double value = Math.max(quantity, 0);
        int scale = kilograms && value < WHOLE_KILOGRAMS_FROM ? 1 : 0;
        return BigDecimal.valueOf(value).setScale(scale, RoundingMode.HALF_UP);
    }
}
