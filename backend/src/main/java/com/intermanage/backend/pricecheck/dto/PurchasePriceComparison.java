package com.intermanage.backend.pricecheck.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Porównanie cen zakupu w sklepach: wiersz = towar (po EAN-ie, a towar wagowy i bez wspólnego EAN-u po połączeniu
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
     * {@code ean}: EAN artykułu pierwszego sklepu z zakupem (bez zer wiodących). {@code weighted}: towar wagowy
     * (rejony {@code 32}-{@code 35}) albo bez EAN-u wspólnego dla sklepów, czyli do połączenia ręcznie.
     * {@code linked}: wiersz łączy artykuły sklepów przez połączenie. {@code spread}: o ile % najwyższa z najniższych
     * cen sklepów jest wyższa od najniższej; {@code null}, gdy kupił tylko jeden sklep.
     */
    public record Row(
            String key,
            String ean,
            String name,
            String nomenclature,
            boolean weighted,
            boolean linked,
            BigDecimal spread,
            List<Cell> cells) {
    }

    /**
     * Sklep w wierszu, w kolejności {@link #stores()}. {@code itm8}: artykuł sklepu ({@code null} = sklep nie ma
     * artykułu w tym wierszu), {@code linkId}: połączenie, które go dołącza. {@code prices}: różne ceny z okresu od
     * najniższej; pusta lista = sklep nie kupił.
     */
    public record Cell(UUID storeId, String itm8, String name, UUID linkId, List<Price> prices) {
    }

    /** Cena zakupu netto za sztukę (kg) i przyjęcia z tą ceną, od najnowszego. */
    public record Price(BigDecimal price, List<Delivery> deliveries) {
    }

    /** Przyjęcie PZ; {@code invoiceId}: faktura KSeF przyjęcia (przypięta albo po numerze), bez niej {@code null}. */
    public record Delivery(
            UUID documentId,
            String number,
            LocalDate date,
            String supplierCode,
            String supplierName,
            BigDecimal quantity,
            BigDecimal price,
            UUID invoiceId,
            String invoiceNumber) {
    }

    /** Artykuły sklepu do połączenia z artykułem wiersza: kupione w okresie i bez odpowiednika w sklepie wiersza. */
    public record LinkTarget(UUID storeId, List<LinkCandidate> candidates) {
    }

    public record LinkCandidate(String itm8, String name, String hint) {
    }
}
