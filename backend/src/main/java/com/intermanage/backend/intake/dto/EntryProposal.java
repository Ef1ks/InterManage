package com.intermanage.backend.intake.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Podgląd zmian dostawy wprowadzanej przez serwer (zapisany w {@code deliveries.entry_proposal}, ten sam zatwierdza
 * człowiek). {@code flags}: uwagi do całej faktury (suma, korekta, kaucje). {@code exportId}: wpis pliku XML po
 * akceptacji. Pozycje bez artykułu ({@code manual}) dają stan „wymaga wprowadzenia ręcznego”.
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
        Instant createdAt) {

    /**
     * Pozycja. {@code known}: artykuł z kartoteki; inaczej nowy z propozycją AI ({@code suggestionId},
     * {@code subfamilyProposals} przy niepewnej podrodzinie). {@code packSize}: sztuk w jednostce z faktury
     * ({@code quantity} i {@code unitNet} już po podzieleniu). {@code linkCode}: kod dostawcy przypięty przez AI do
     * artykułu (zapis przypięcia po akceptacji). {@code priceSource}: skąd cena sprzedaży.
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
            boolean manual) {
    }
}
