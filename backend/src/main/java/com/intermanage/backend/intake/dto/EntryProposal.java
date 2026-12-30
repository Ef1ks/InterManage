package com.intermanage.backend.intake.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Podgląd zmian dostawy wprowadzanej przez serwer (zapisany w {@code deliveries.entry_proposal}, ten sam zatwierdza
 * człowiek). {@code flags}: uwagi do całej faktury (suma, korekta, kaucje). {@code exportId}: wpis pliku XML po
 * akceptacji. Pozycje bez artykułu ({@code manual}) dają stan „wymaga wprowadzenia ręcznego”, dopóki człowiek nie
 * przypisze im artykułów w podglądzie. {@code invoiceDeposit}: kaucja z faktury (pozycje kaucji i Rozliczenie),
 * {@code expectedDeposit}: kaucja z kart artykułów po ustawieniu kodów z pozycji (w podglądach sprzed sprawdzania
 * kaucji puste).
 */
public record EntryProposal(
        UUID invoiceId,
        String invoiceNumber,
        LocalDate issueDate,
        String sellerName,
        String sellerNip,
        UUID supplierId,
        String supplierCode,
        boolean fresh,
        BigDecimal invoiceNet,
        BigDecimal linesNet,
        List<String> flags,
        List<Line> lines,
        int skippedDeposits,
        UUID exportId,
        Instant createdAt,
        BigDecimal invoiceDeposit,
        BigDecimal expectedDeposit) {

    /**
     * Pozycja. {@code known}: artykuł z kartoteki; inaczej nowy z propozycją AI ({@code suggestionId},
     * {@code subfamilyProposals} przy niepewnej podrodzinie). {@code packSize}: sztuk w jednostce z faktury
     * ({@code quantity} i {@code unitNet} już po podzieleniu). {@code linkCode}: kod dostawcy przypięty przez AI do
     * artykułu (zapis przypięcia po akceptacji). {@code priceSource}: skąd cena sprzedaży. {@code flags}: uwagi do
     * sprawdzenia (automat ich nie przepuszcza), {@code notes}: co automat poprawił sam (nazwa skrócona, EAN z innego
     * pola). {@code catalogDepositCode}: kod kaucji z kartoteki, {@code depositCode}: kod kaucji, który makro ustawi na
     * karcie (pusty = bez zmiany). {@code extraEan}: EAN z faktury, który AI uznało za nowy kod artykułu z kartoteki
     * (pozycja idzie na ten artykuł, a kod trzeba dopisać w programie sklepu). {@code picked}: artykuł pozycji bez
     * EAN-u wybrał człowiek w podglądzie (bez niego, z {@code linkCode}, wybrało go AI); pozycja bez artykułu
     * ({@code manual}) ma w {@code linkCode} kod do przypięcia.
     */
    public record Line(
            int no,
            String invoiceName,
            String invoiceUnit,
            String ean,
            String itm8,
            String name,
            String brand,
            boolean known,
            String linkCode,
            BigDecimal invoiceQuantity,
            BigDecimal invoiceUnitNet,
            Integer packSize,
            String packSource,
            BigDecimal quantity,
            BigDecimal unitNet,
            BigDecimal lineNet,
            BigDecimal vatPercent,
            BigDecimal catalogVat,
            BigDecimal previousPurchase,
            BigDecimal currentSalePrice,
            BigDecimal cadencierPrice,
            BigDecimal suggestedPrice,
            BigDecimal salePrice,
            String priceSource,
            BigDecimal margin,
            String subfamilyCode,
            List<String> subfamilyProposals,
            String unit,
            BigDecimal netContent,
            String suggestionStatus,
            UUID suggestionId,
            String supplierCode,
            String cn,
            List<String> flags,
            boolean manual,
            Short catalogDepositCode,
            Short depositCode,
            String extraEan,
            List<String> notes,
            boolean picked,
            List<RecentPurchase> recentPurchases,
            Kitchen kitchen) {

        public boolean forKitchen() {
            return kitchen != null && kitchen.marked();
        }
    }

    /**
     * „Na kuchnię”: produkt zużywa kuchnia, klient go nie kupuje ({@code KitchenArticles}). {@code reason}: skąd to
     * wiadomo. Pozycja bez oznaczenia (i podgląd sprzed 30.12.2026) ma {@code kitchen} puste.
     */
    public record Kitchen(boolean marked, String reason) {
    }

    /**
     * Przyjęcie PZ artykułu z ceną zakupu za sztukę (do 3 ostatnich, od najnowszego). Z nich jest
     * {@code previousPurchase} pozycji (z dwóch wyższa, z trzech środkowa, żeby jedna dostawa w cenie promocyjnej
     * zakupu nie była punktem odniesienia); bez przyjęć {@code previousPurchase} to cena zakupu z kartoteki, a lista jest
     * pusta (w podglądach sprzed 11.12.2026 {@code null}).
     */
    public record RecentPurchase(LocalDate date, String supplierName, BigDecimal price) {
    }
}
