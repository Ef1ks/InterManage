package com.intermanage.backend.pricecheck.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Artykuły w sklepach (ceny sprzedaży i zakupu): wiersz = towar (po EAN-ie, a towar wagowy i bez wspólnego EAN-u po połączeniu
 * artykułów sklepów), kolumna = sklep. Strona wierszy od {@code offset}; {@code total} to liczba wierszy po filtrach.
 */
public record PurchasePriceComparison(
        LocalDate from,
        LocalDate to,
        List<Store> stores,
        int total,
        int offset,
        boolean hasMore,
        List<Row> rows) {

    public record Store(UUID id, String number, String name) {
    }

    /**
     * Artykuły sklepów są w jednym wierszu, gdy mają wspólny EAN (główny albo multikod) albo są połączone.
     * {@code ean}: EAN artykułu pierwszego sklepu z zakupem (bez zer wiodących). {@code weighted}: towar wagowy
     * (rejony {@code 32}-{@code 35}) albo bez używalnego EAN-u, czyli do połączenia ręcznie.
     * {@code linked}: wiersz łączy artykuły sklepów przez połączenie. {@code spread}: o ile % najwyższa z najniższych
     * cen sklepów jest wyższa od najniższej; {@code null}, gdy kupił tylko jeden sklep albo przy {@code packSuspect}.
     * {@code packSuspect}: ceny sklepów różnią się mniej więcej całą wielokrotnością (2, 4, 6, 12…), czyli najpewniej
     * inne opakowanie (4-pak i sztuka). {@code cadencier}: artykuł choć jednego sklepu jest w cadencier.
     */
    public record Row(
            String key,
            String ean,
            String name,
            String brand,
            String nomenclature,
            boolean weighted,
            boolean linked,
            boolean packSuspect,
            boolean cadencier,
            BigDecimal spread,
            List<Cell> cells) {
    }

    /**
     * Sklep w wierszu, w kolejności {@link #stores()}. {@code itm8}: artykuł sklepu ({@code null} = sklep nie ma
     * artykułu w tym wierszu), {@code linkId}: połączenie, które go dołącza. {@code packFactor}: ile sztuk porównania
     * (sztuk artykułu pierwszego sklepu w wierszu) to sztuka tego artykułu, np. 4, gdy sklep przyjmuje 4-pak jako
     * jedną sztukę (z multikodów z liczbą sztuk); 1 = ta sama jednostka. {@code cadencierPrice}: cena z cadencier
     * sklepu ({@code null} = poza cadencier). {@code prices}: różne ceny z okresu od najniższej; pusta lista = sklep
     * nie kupił. {@code salePrice}: zwykła (katalogowa) cena sprzedaży brutto sztuki tego sklepu, {@code null} bez ceny
     * w kartotece albo dla towaru spoza niej. {@code promo}: promocja trwająca dziś, niższa od zwykłej ceny i spoza
     * gazetki.
     */
    public record Cell(UUID storeId, String itm8, String name, String brand, UUID linkId, BigDecimal packFactor,
            BigDecimal cadencierPrice,
            BigDecimal salePrice,
            Promo promo,
            List<Price> prices,
            boolean formerCode) {
    }

    /** Promocja trwająca dziś: cena brutto sztuki sklepu i okres ({@code from} bywa nieznany). */
    public record Promo(BigDecimal price, LocalDate from, LocalDate to) {
    }

    /**
     * Cena zakupu netto za sztukę porównania (sztuka albo kg artykułu pierwszego sklepu w wierszu) i przyjęcia z tą
     * ceną, od najnowszego. {@code outlier}: cena co najmniej 3 razy niższa od mediany dostaw sklepu (gratis na bonie,
     * krótki termin, błąd), nie liczy się do najniższej ceny sklepu ani różnicy.
     */
    public record Price(BigDecimal price, boolean outlier, List<Delivery> deliveries) {
    }

    /**
     * Przyjęcie PZ z ceną za jego własną sztukę ({@code price}) i {@code packFactor} jak w {@link Cell};
     * {@code invoiceId}: faktura KSeF przyjęcia (przypięta albo po numerze), bez niej {@code null}.
     */
    public record Delivery(
            UUID documentId,
            String number,
            LocalDate date,
            String supplierCode,
            String supplierName,
            BigDecimal quantity,
            BigDecimal price,
            BigDecimal packFactor,
            UUID invoiceId,
            String invoiceNumber) {
    }

    /** Artykuły sklepu do połączenia z artykułem wiersza: kupione w okresie i bez odpowiednika w sklepie wiersza. */
    public record LinkTarget(UUID storeId, List<LinkCandidate> candidates) {
    }

    public record LinkCandidate(String itm8, String name, String brand, String nomenclature, String hint) {
    }
}
