package com.intermanage.backend.assistant.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Artykuł, o który pytano, przy odpowiedzi asystenta: dane z karty artykułu z chwili odpowiedzi. {@code nomenclature}:
 * rejon › rodzina › podrodzina; {@code marginPercent}: marża z ceny sprzedaży i zakupu z kartoteki, od brutto;
 * {@code caseSize}: karton, pusty przy owocach i warzywach (1401); {@code suppliers}: ostatni różni dostawcy z przyjęć;
 * {@code leafletPromotion}, {@code tillPromotion}: ostatnia (też trwająca) gazetka i promocja z kasy; {@code losses}:
 * straty w okresach, o które pytano; {@code pluCode}, {@code scaleCode}: numer PLU wagi i kod 24; {@code store}: inny sklep, z którego są dane, pusty = sklep rozmowy. Czego nie
 * ma, zostaje puste i karta tego nie pokazuje.
 */
public record AssistantArticle(
        String itm8,
        String ean,
        String name,
        String brand,
        String unit,
        Boolean active,
        BigDecimal stock,
        BigDecimal rotation,
        BigDecimal caseSize,
        BigDecimal salePrice,
        BigDecimal purchasePrice,
        BigDecimal vatPercent,
        BigDecimal marginPercent,
        BigDecimal promoPrice,
        LocalDate promoFrom,
        LocalDate promoTo,
        boolean cadencier,
        String nomenclature,
        LocalDateTime reportGeneratedAt,
        List<Supplier> suppliers,
        LeafletPromotion leafletPromotion,
        TillPromotion tillPromotion,
        List<Loss> losses,
        Store store,
        String pluCode,
        String scaleCode) {

    /** Karty zapisane przed dodaniem dostawców i strat nie mają tych list. */
    public AssistantArticle {
        suppliers = suppliers == null ? List.of() : suppliers;
        losses = losses == null ? List.of() : losses;
    }

    /** Sklep, z którego są dane karty. */
    public record Store(String number, String name) {
    }

    /** Dostawca z dniem ostatniego przyjęcia artykułu. */
    public record Supplier(String code, String name, LocalDate lastDelivery) {
    }

    /** Gazetka: MEA z numerem i tytułem albo gazetka sklepu z pliku (numer i tytuł puste). */
    public record LeafletPromotion(String number, String title, LocalDate from, LocalDate to) {
    }

    /** Promocja z kasy: cena promocyjna i zwykła. */
    public record TillPromotion(BigDecimal price, BigDecimal regularPrice, LocalDate from, LocalDate to) {
    }

    /** Straty okresu: wartość zakupu netto likwidacji i % sprzedaży brutto (pusty bez sprzedaży). */
    public record Loss(LocalDate from, LocalDate to, BigDecimal value, BigDecimal percent) {
    }
}
