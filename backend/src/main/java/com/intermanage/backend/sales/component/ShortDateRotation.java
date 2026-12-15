package com.intermanage.backend.sales.component;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.function.ToDoubleFunction;

import com.intermanage.backend.sales.component.InStockSales.Period;

/**
 * Czy artykuł to towar z krótkim terminem: kupiony okazyjnie i wyprzedany dużo szybciej, niż sprzedaje się jego rodzina
 * i on sam na co dzień. Jego brak nic nie mówi, bo to jednorazowa okazja.
 *
 * <p>Przechodzimy dostawy od najstarszej. Artykuł wchodzi do kategorii po dostawie spoza bazy z nagłą rotacją, a wychodzi
 * dopiero po kolejnej dostawie, po której sprzedaje się wyraźnie wolniej. Gdy rośnie sprzedaż całej rodziny, rotacja po
 * dostawie jest dzielona przez ten wzrost ({@link FamilyGrowth}). Niczego nie zapisujemy: wynik bierze się z
 * historii i z ostatniego ręcznego przeniesienia.
 */
public final class ShortDateRotation {

    /** Ile razy szybciej od średniej rodziny musi się sprzedawać. */
    private static final double FAMILY_RATIO = 4;
    /** Ile razy szybciej od własnej zwykłej rotacji: stały hit rodziny nie jest krótkim terminem. */
    private static final double OWN_RATIO = 3;
    /** Poniżej takiej sprzedaży po dostawie (i rotacji tygodniowej) różnice to przypadek. */
    private static final double MIN_SOLD = 10;
    /** Towar z krótkim terminem nie leży dłużej: taka rotacja przez ponad 30 dni na stanie to już zwykła sprzedaż. */
    private static final int MAX_DAYS = 30;
    /** Rotacja niższa niż taka część poprzedniej jest znacznie inna i kończy krótki termin. */
    private static final double SIMILAR_SHARE = 0.5;
    /** Dostawa sprzed mniej niż tylu dni jeszcze nie pokazuje rotacji, więc nie kończy krótkiego terminu. */
    private static final int MIN_DAYS_TO_JUDGE = 3;

    private ShortDateRotation() {
    }

    /** Ręczne przeniesienie z dnia {@code day}: do krótkiego terminu albo między zwykłe artykuły. */
    public record Manual(boolean shortDate, LocalDate day) {
    }

    /**
     * @param history      dostawy artykułu z ich sprzedażą i sprzedaż sprzed pierwszej z nich, null = brak
     * @param familyWeekly średnia rotacja tygodniowa pozostałych artykułów rodziny, null = za mało artykułów
     * @param growth       ile razy lepiej niż zwykle sprzedawała się rodzina po dostawie, najmniej 1
     * @param manual       ostatnie ręczne przeniesienie albo null
     * @param lastDay      ostatni dzień z wgraną sprzedażą
     */
    public static boolean isShortDate(InStockSales.History history, Double familyWeekly,
            ToDoubleFunction<Period> growth, Manual manual, LocalDate lastDay) {
        Walk walk = new Walk(familyWeekly, lastDay);
        boolean pending = manual != null;
        if (history != null) {
            if (history.before() != null) {
                walk.addRegular(history.before().sold().doubleValue(), history.before().days());
            }
            for (Period period : history.periods()) {
                if (pending && period.start().isAfter(manual.day())) {
                    walk.move(manual.shortDate());
                    pending = false;
                }
                walk.next(period, growth.applyAsDouble(period));
            }
        }
        if (pending) {
            walk.move(manual.shortDate());
        }
        return walk.shortDate;
    }

    private static final class Walk {

        private final Double familyWeekly;
        private final LocalDate lastDay;
        private boolean shortDate;
        /** Rotacja, z którą artykuł trafił do kategorii. */
        private double shortWeekly;
        private double shortSold;
        private int shortDays;
        private double regularSold;
        private int regularDays;
        /** Rotacja po ostatniej dostawie; gdy żadnej nie było, każda zwykła rotacja jest inna od poprzedniej. */
        private double lastWeekly = Double.POSITIVE_INFINITY;

        Walk(Double familyWeekly, LocalDate lastDay) {
            this.familyWeekly = familyWeekly;
            this.lastDay = lastDay;
        }

        void next(Period period, double growth) {
            boolean enough = period.sold().doubleValue() >= MIN_SOLD;
            double sold = period.sold().doubleValue() / growth;
            double weekly = sold * 7 / period.days();
            boolean sudden = enough && isSudden(weekly, period.days());
            if (shortDate) {
                boolean tooEarly = ChronoUnit.DAYS.between(period.start(), lastDay) + 1 < MIN_DAYS_TO_JUDGE;
                if (sudden || tooEarly || weekly >= shortWeekly * SIMILAR_SHARE) {
                    shortSold += sold;
                    shortDays += period.days();
                    if (shortDays > MAX_DAYS) {
                        endAsRegular();
                    }
                } else {
                    shortDate = false;
                    addRegular(sold, period.days());
                }
            } else if (sudden && period.outsideBase()) {
                start(weekly);
                shortSold = sold;
                shortDays = period.days();
            } else {
                addRegular(sold, period.days());
            }
            lastWeekly = weekly;
        }

        void move(boolean toShortDate) {
            if (toShortDate && !shortDate) {
                start(lastWeekly);
            } else if (!toShortDate && shortDate) {
                endAsRegular();
            }
        }

        void addRegular(double sold, int days) {
            regularSold += sold;
            regularDays += days;
        }

        private void start(double weekly) {
            shortDate = true;
            shortWeekly = weekly;
            shortSold = 0;
            shortDays = 0;
        }

        /** Szybka sprzedaż okazała się zwykłą rotacją artykułu, więc kolejna taka dostawa nie jest już nagła. */
        private void endAsRegular() {
            shortDate = false;
            addRegular(shortSold, shortDays);
        }

        private boolean isSudden(double weekly, int days) {
            return familyWeekly != null && weekly >= MIN_SOLD && days <= MAX_DAYS
                    && weekly >= FAMILY_RATIO * familyWeekly
                    && weekly >= OWN_RATIO * regularSold * 7 / Math.max(regularDays, 7);
        }
    }
}
