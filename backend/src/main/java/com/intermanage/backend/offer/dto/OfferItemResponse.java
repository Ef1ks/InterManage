package com.intermanage.backend.offer.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.product.entity.ExternalPhotoSource;

/**
 * Towar na liście zamawiacza, z cenami wszystkich hurtowni od najtańszej. {@code reference}: ostatni zakup do
 * porównania, {@code difference}: o ile procent najtańsza oferta jest droższa (ujemne = taniej). {@code potential}:
 * rotacja w sklepie zaprzyjaźnionym, gdy u nas jej nie ma. {@code subfamilyByAi}: podrodzinę dobrał model.
 * {@code pieces}: tyle sztuk ma nasz artykuł (wielopak); ceny, stany i rotacja są już przeliczone na sztuki.
 * {@code photoSource}: zapasowe źródło zdjęcia (puste = portal).
 */
public record OfferItemResponse(String key, String name, String ean, BigDecimal vatRate, boolean deposit,
        String subfamilyCode, boolean subfamilyByAi, List<OfferPriceResponse> offers, int pieces, Article article,
        boolean cadencier, BigDecimal basePrice, BigDecimal baseDifference, Purchase reference, BigDecimal difference,
        boolean deal, boolean suspicious, BigDecimal marginPercent, Potential potential, List<Purchase> purchases,
        List<StoreView> stores, boolean photoChecked, String photoUrl, String photoThumbnailUrl,
        ExternalPhotoSource photoSource) {

    /** Artykuł naszego sklepu; {@code weekly}: sprzedaż na tydzień w dniach, w których był na stanie. */
    public record Article(String itm8, String name, BigDecimal stock, BigDecimal weekly, Integer inStockDays,
            BigDecimal salePrice, BigDecimal marginPercent) {
    }

    /** Zakup za sztukę netto; {@code own}: nasz sklep; bez daty = cena z kartoteki. */
    public record Purchase(String storeNumber, boolean own, String supplierName, LocalDate date, BigDecimal price,
            BigDecimal quantity, boolean base) {
    }

    public record Potential(String storeNumber, BigDecimal weekly, Integer inStockDays) {
    }

    /** Sklep zaprzyjaźniony. {@code accessible}: konto ma do niego dostęp, więc może otworzyć statystyki. */
    public record StoreView(UUID storeId, String storeNumber, String storeName, boolean accessible, String itm8,
            String name, BigDecimal stock, BigDecimal weekly, Integer inStockDays, BigDecimal salePrice,
            BigDecimal marginPercent) {
    }
}
