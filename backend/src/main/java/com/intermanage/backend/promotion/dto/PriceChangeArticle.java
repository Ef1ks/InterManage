package com.intermanage.backend.promotion.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Artykuł do okna „Zmień cenę” na karcie artykułu. {@code salePrice}: obecna cena brutto bez promocji (z udanej zmiany,
 * której nie ma jeszcze w raporcie kartoteki, albo z kartoteki), {@code lastPurchasePrice}: netto z ostatniego przyjęcia
 * ({@code lastPurchaseDate}), a bez niego z kartoteki. {@code allowed}: osoba może zmieniać ceny (Kierownik i wyżej).
 * {@code order}: ostatnia nieanulowana zmiana ceny tego artykułu, puste = nie było.
 */
public record PriceChangeArticle(String itm8, String ean, String name, BigDecimal vatPercent, BigDecimal salePrice,
        BigDecimal lastPurchasePrice, LocalDate lastPurchaseDate, BigDecimal requiredMargin, boolean allowed,
        Order order) {

    /** {@code price} i {@code newPurchasePrice}: zlecone ceny, puste = bez zmiany. */
    public record Order(PromotionRequestResponse request, BigDecimal price, BigDecimal newPurchasePrice,
            Instant createdAt) {
    }
}
