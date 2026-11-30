package com.intermanage.backend.promotion.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Promocje kończące się od {@code from} do {@code to}, do sprawdzenia na sali, czy oznaczenia zdjęto.
 *
 * @param today dzień sklepu, od którego liczą się „po końcu” i „kończy się dziś”
 */
public record EndingPromotions(LocalDate today, LocalDate from, LocalDate to, List<Item> items) {

    /**
     * Promocja artykułu z dniem końca.
     *
     * @param source {@code LIST} lista promocji, {@code TILL} plik kasy
     * @param next kolejna promocja w innej cenie od następnego dnia (oznaczenia trzeba wymienić, nie zdjąć)
     * @param removal oznaczenie „zdjęte”, puste = jeszcze nie
     */
    public record Item(String itm8, String ean, String name, String brand, BigDecimal stock, String regionCode,
            String regionName, LocalDate startDate, LocalDate endDate, BigDecimal promoPrice,
            BigDecimal regularPrice, String source, Next next, Removal removal) {
    }

    public record Next(LocalDate from, LocalDate to, BigDecimal promoPrice) {
    }

    public record Removal(UUID id, Instant removedAt, String removedBy) {
    }
}
