package com.intermanage.backend.produce.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Kontrola cen zakupów świeżych: dostawy z pozycjami do ustawienia cen i sklepy do porównania cen (zaprzyjaźnione i inne sklepy
 * użytkownika). Pozycja ma cenę sprzedaży z kartoteki teraz ({@code salePrice}) i z chwili wczytania
 * ({@code loadedPrice}), promocję z listy promocji i ceny tego artykułu w sklepach do porównania.
 */
public record ProduceOverview(List<StoreRef> stores, List<Batch> batches) {

    public record StoreRef(UUID id, String number, String name) {
    }

    /**
     * {@code source}: BASE (dostawa z bazy: cena sugerowana = Cena BL) albo INVOICE (faktura: cena sugerowana z
     * marży). {@code hidesUnchangedAt}: po tej chwili niezmienione pozycje znikną (2 h po pierwszej zmianie ceny).
     */
    public record Batch(UUID id, String source, String supplierName, String documentNumber, LocalDate documentDate,
            Instant createdAt, String createdBy, Instant firstChangeAt, Instant hidesUnchangedAt, int lineCount,
            int changedCount, List<Line> lines) {
    }

    /**
     * {@code basePrice}: cena dla klienta z dokumentu bazy (C_Publi), przy fakturze pusta. {@code promoPrice} i
     * {@code promoTo}: trwająca promocja (cena katalogowa = {@code salePrice}); nowa cena takiego artykułu idzie makrem
     * ceny zwykłej, nie plikiem zmiany cen. {@code newArticle}: nowy artykuł z faktury (szkic), {@code itm8} jest
     * dopiero po imporcie kartoteki. {@code otherDeliveries}: ten sam artykuł w innych dostawach z 14 dni (artykuł jest
     * w tabeli raz, w najnowszej dostawie), od najnowszej. {@code category}: zakładka VEGETABLES (warzywa), MEAT
     * (mięso z lady) albo OTHER (inne artykuły dostawcy „z faktur”).
     */
    public record Line(UUID id, int lineNo, String itm8, boolean newArticle, String category, String ean, String name, String brand, BigDecimal quantity,
            BigDecimal purchaseNet, BigDecimal vatPercent, BigDecimal basePrice, BigDecimal suggestedPrice,
            BigDecimal loadedPrice, BigDecimal salePrice, BigDecimal promoPrice, LocalDate promoTo,
            List<StorePrice> stores, List<OtherDelivery> otherDeliveries) {
    }

    /**
     * Ten sam artykuł w innej dostawie: ilość, zakup i dostawca z tamtego dokumentu; {@code newPrice}, gdy wtedy
     * zmieniono cenę.
     */
    public record OtherDelivery(UUID batchId, String source, String supplierName, String documentNumber,
            LocalDate documentDate, BigDecimal quantity, BigDecimal purchaseNet, BigDecimal newPrice) {
    }

    /**
     * Cena sprzedaży artykułu w innym sklepie: ten sam ITM8 albo artykuł połączony ({@code linkId}). Sklep bez
     * artykułu nie ma wpisu.
     */
    public record StorePrice(UUID storeId, String itm8, String name, BigDecimal salePrice, UUID linkId) {
    }
}
