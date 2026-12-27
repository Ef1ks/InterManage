package com.intermanage.backend.market.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Zmiany cen na kasie: ręczne (kasjer, metoda ZC) bez papierosów i osobno promocje naliczone przez kasę.
 * {@code cashiersVisible}: osoba widzi nazwiska kasjerów (Kierownik i wyżej); bez tego {@code cashier} jest puste.
 * {@code missingDays}: dni okresu, których raport nie jest pobrany (dziś nigdy nie jest).
 */
public record TillPriceChangesReport(LocalDate from, LocalDate to, boolean cashiersVisible, List<LocalDate> missingDays,
        int manualChanges, BigDecimal manualValue, int hiddenTobacco, List<Fix> fixes, List<Line> lines,
        long promoChanges, BigDecimal promoValue, List<Promo> promos) {

    /**
     * Ta sama ręczna zmiana co najmniej na dwóch paragonach jednego dnia: cena w systemie jest pewnie zła.
     * {@code currentPrice}: dzisiejsza cena z kartoteki (w trakcie promocji promocyjna), {@code corrected}: już taka, jaką
     * wbijali kasjerzy.
     */
    public record Fix(String ean, String itm8, String name, BigDecimal priceBefore, BigDecimal priceAfter, int receipts,
            int cashiers, BigDecimal quantity, BigDecimal value, LocalDate lastDay, BigDecimal currentPrice,
            boolean corrected) {
    }

    /** Ręczna zmiana na jednym paragonie, sztuki tego samego artykułu razem. */
    public record Line(LocalDateTime soldAt, String till, String receipt, String cashier, String ean, String itm8,
            String name, BigDecimal quantity, BigDecimal priceBefore, BigDecimal priceAfter, BigDecimal value,
            String method) {
    }

    public record Promo(String ean, String itm8, String name, long changes, BigDecimal quantity, BigDecimal value) {
    }
}
