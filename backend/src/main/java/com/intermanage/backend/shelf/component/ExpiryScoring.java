package com.intermanage.backend.shelf.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.intermanage.backend.shelf.entity.BatchStatus;

/**
 * Reguły dat ważności bez bazy: dni alertu z wyjątków, okno alertu i wskaźnik prawdopodobieństwa, że partia leży
 * jeszcze na półce.
 *
 * <p>Wskaźnik = sprzedaż artykułu od dnia partii / (ilość partii + stare sztuki z pytania przy wykładaniu). Poniżej
 * 1,0 towar niemal na pewno leży (czerwony), od 1,0 do 2,5 do sprawdzenia (żółty), ponad 2,5 prawdopodobnie zeszło
 * (szary). Każda partia liczy się osobno, więc zamknięcie jednej nie zmienia pozostałych.
 */
public final class ExpiryScoring {

    public static final BigDecimal HIGH_RISK_BELOW = BigDecimal.ONE;
    public static final BigDecimal LIKELY_SOLD_ABOVE = new BigDecimal("2.5");

    public enum Risk {
        HIGH_RISK,
        MEDIUM_RISK,
        LIKELY_SOLD
    }

    /** Dni alertu i pytanie o stare sztuki dla artykułu. */
    public record Rule(int alertDays, boolean askLegacy) {
    }

    private ExpiryScoring() {
    }

    /**
     * Najbardziej szczegółowa reguła: artykuł, podrodzina (6 cyfr), rodzina (4), rejon (2), na końcu domyślne dni
     * sklepu bez pytania o stare sztuki.
     */
    public static Rule rule(String itm8, String subfamilyCode, Map<String, Rule> byItm8, Map<String, Rule> byCode,
            int defaultDays) {
        Rule article = byItm8.get(itm8);
        if (article != null) {
            return article;
        }
        if (subfamilyCode != null) {
            for (int length : List.of(6, 4, 2)) {
                if (subfamilyCode.length() >= length) {
                    Rule rule = byCode.get(subfamilyCode.substring(0, length));
                    if (rule != null) {
                        return rule;
                    }
                }
            }
        }
        return new Rule(defaultDays, false);
    }

    /**
     * Partia jest na liście obchodu: data minus dni alertu najpóźniej dziś. Przeceniona wraca dopiero w dniu daty
     * ważności (przecena wycisza alert).
     */
    public static boolean inAlert(BatchStatus status, LocalDate expiryDate, int alertDays, LocalDate today) {
        if (!status.isOpen()) {
            return false;
        }
        if (status == BatchStatus.DISCOUNTED) {
            return !expiryDate.isAfter(today);
        }
        return !expiryDate.minusDays(alertDays).isAfter(today);
    }

    /** Wskaźnik do dwóch miejsc; bez ilości ({@code null}) partia nie ma czego sprzedać. */
    public static BigDecimal score(BigDecimal sold, BigDecimal quantity, BigDecimal legacy) {
        BigDecimal base = (quantity == null ? BigDecimal.ZERO : quantity)
                .add(legacy == null ? BigDecimal.ZERO : legacy);
        if (base.signum() <= 0) {
            return null;
        }
        BigDecimal value = sold == null || sold.signum() < 0 ? BigDecimal.ZERO : sold;
        return value.divide(base, 2, RoundingMode.HALF_UP);
    }

    public static Risk risk(BigDecimal score) {
        if (score == null) {
            return Risk.LIKELY_SOLD;
        }
        if (score.compareTo(HIGH_RISK_BELOW) < 0) {
            return Risk.HIGH_RISK;
        }
        return score.compareTo(LIKELY_SOLD_ABOVE) > 0 ? Risk.LIKELY_SOLD : Risk.MEDIUM_RISK;
    }

    /** Strażnik kolejności: nowa partia z krótszą datą niż najstarsza stojąca na półce. */
    public static boolean shorterThanShelf(LocalDate newExpiry, LocalDate oldestOnShelf) {
        return oldestOnShelf != null && newExpiry.isBefore(oldestOnShelf);
    }
}
