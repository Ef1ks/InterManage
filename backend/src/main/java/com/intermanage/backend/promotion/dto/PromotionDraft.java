package com.intermanage.backend.promotion.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Promocja artykułu przed zatwierdzeniem: cena brutto, okres i marża od ostatniego zakupu. {@code dateFrom} pusta = od
 * dnia makra. {@code dateTo} pusta = zmiana ceny zwykłej od dziś (bez Promo i bez końca), {@code regularPrice} to
 * wtedy cena obecna. {@code requiredMargin}: marża wymagana artykułu jak we wprowadzaniu danych (stała marża dostawcy
 * ostatniego zakupu albo marża z nomenklatury), pusta = bez progu. {@code warning}: o co trzeba zapytać przed założeniem, pusty = nic.
 * {@code newPurchasePrice}: nowa cena zakupu netto na karcie artykułu (tylko przy zmianie ceny), od niej liczy się wtedy
 * marża; {@code price} jest pusta, gdy zmienia się sama cena zakupu.
 */
public record PromotionDraft(String itm8, String ean, String name, String brand, BigDecimal price,
        LocalDate dateFrom, LocalDate dateTo, BigDecimal regularPrice, BigDecimal lastPurchasePrice,
        LocalDate lastPurchaseDate, BigDecimal marginPercent, BigDecimal requiredMargin, Warning warning,
        BigDecimal newPurchasePrice) {

    public enum Warning {
        /** Marża od ostatniego zakupu poniżej wymaganej albo sprzedaż ze stratą (też bez marży wymaganej). */
        LOW_MARGIN,
        /** Bez ceny zakupu albo stawki VAT marży nie da się policzyć. */
        UNKNOWN_MARGIN,
        /** Cena promocji nie jest niższa od zwykłej (przy zmianie ceny nie ostrzega). */
        NOT_CHEAPER
    }
}
