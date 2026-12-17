package com.intermanage.backend.produceorder.component;

/**
 * Czy stan artykułu warzyw w kartotece wygląda na błędny. Bez bazy: dostaje sprzedaż dzień po dniu, dostawy z okresu
 * trwałości i stan. Ilości w jednostce artykułu (kg na wagę, inaczej sztuki), wartość w cenie zakupu.
 *
 * <p>Sprawdzone na 06713 (11 inwentaryzacji warzyw, 08.2025-11.2026; stany odtworzone z dokumentów): lista z
 * tygodnia przed inwentaryzacją, po 10 pozycji dziennie, wskazała ok. 12 artykułów, które złapały 22% kwoty różnic
 * inwentaryzacji (tyle co 10 największych stanów, ale z powodem). Ciszy w sprzedaży przy stanie historia nie pokazuje,
 * bo sklep zamawiał bez stanów; przy zamawianiu ze stanami fałszywy stan nie zamawia towaru, półka pustoszeje i właśnie
 * ta cisza go zdradza.
 */
public final class StockCheck {

    /** Okno sprzedaży do średniej i regularności. */
    public static final int SALES_DAYS = 28;
    /** Dni dostaw bez trwałości z kalendarza i granice trwałości (ziemniaki leżą dłużej, ale nie kwartał). */
    public static final int DEFAULT_SHELF_DAYS = 7;
    public static final int MIN_SHELF_DAYS = 3;
    public static final int MAX_SHELF_DAYS = 21;
    /** Najmniej dni bez sprzedaży, żeby cisza coś znaczyła. */
    static final int IDLE_DAYS = 2;
    /** Regularny towar: sprzedaje się w co drugi dzień z okna. */
    static final double REGULAR_SHARE = 0.5;
    /** Drobne różnice nie warte chodzenia na stoisko. */
    public static final double MIN_VALUE = 5;

    public enum Reason {
        /** Stan poniżej zera: na pewno błędny. */
        NEGATIVE,
        /** Na stanie, a regularny towar od kilku dni się nie sprzedaje: najpewniej go nie ma. */
        NOT_SELLING,
        /** Na stanie więcej, niż przyszło w czasie trwałości: reszta już się zepsuła albo jej nie było. */
        OLDER_THAN_DELIVERIES
    }

    /**
     * @param stock       stan z kartoteki
     * @param sales       sprzedaż z {@link #SALES_DAYS} dni, od najstarszego; ostatni = ostatni dzień sprzedaży sklepu
     * @param received    przyjęte w ostatnich {@code shelfDays} dniach przed stanem; {@code null} = dostaw nie znamy
     * @param shelfDays   ile dni dostaw liczy się do {@code received}
     * @param unitCost    cena zakupu jednostki; {@code null} = nieznana
     */
    public record Input(double stock, double[] sales, Double received, int shelfDays, Double unitCost) {
    }

    /**
     * @param suspect  ile stanu jest najpewniej błędne
     * @param value    to w cenie zakupu (0 przy nieznanej cenie)
     * @param average  średnia sprzedaż dzienna z okna
     * @param idleDays dni bez sprzedaży na końcu okna
     */
    public record Finding(Reason reason, double suspect, double value, double average, int idleDays) {
    }

    private StockCheck() {
    }

    /** Dni trwałości do dostaw: z kalendarza w granicach, bez niego tydzień. */
    public static int shelfDays(Integer shelfLife) {
        return shelfLife == null ? DEFAULT_SHELF_DAYS : Math.clamp(shelfLife, MIN_SHELF_DAYS, MAX_SHELF_DAYS);
    }

    /** Najmocniejszy powód albo {@code null}, gdy stan wygląda dobrze (albo różnica jest drobna). */
    public static Finding check(Input input) {
        double[] sales = input.sales();
        double total = 0;
        int soldDays = 0;
        for (double day : sales) {
            total += Math.max(day, 0);
            soldDays += day > 0 ? 1 : 0;
        }
        double average = sales.length == 0 ? 0 : total / sales.length;
        int idle = 0;
        for (int i = sales.length - 1; i >= 0 && sales[i] <= 0; i--) {
            idle++;
        }
        double stock = input.stock();
        double cost = input.unitCost() == null ? 0 : input.unitCost();
        Finding finding = null;
        if (stock < 0) {
            finding = new Finding(Reason.NEGATIVE, -stock, -stock * cost, average, idle);
        } else if (stock > 0 && idle >= IDLE_DAYS && soldDays >= sales.length * REGULAR_SHARE
                && average * idle >= 1) {
            finding = new Finding(Reason.NOT_SELLING, stock, stock * cost, average, idle);
        } else if (stock > 0 && input.received() != null) {
            // Dzień sprzedaży zapasu na towar z dostawy sprzed okna, która jeszcze się nie skończyła.
            double excess = stock - input.received() - Math.max(1, average);
            if (excess > 0) {
                double suspect = stock - input.received();
                finding = new Finding(Reason.OLDER_THAN_DELIVERIES, suspect, suspect * cost, average, idle);
            }
        }
        if (finding == null || (cost > 0 && finding.value() < MIN_VALUE)) {
            return null;
        }
        return finding;
    }
}
