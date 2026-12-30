package com.intermanage.backend.intake.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import com.intermanage.backend.ksef.dto.KsefInvoiceSummary;

/**
 * Faktura KSeF do ręcznego przypięcia do dostawy. {@code takenBy}: data innej dostawy, która ją ma (wtedy przypiąć
 * się nie da); {@code entered}: już wprowadzona w sklepie (przypięta zablokuje drugie wprowadzenie). {@code supplyDate}:
 * data dostawy z faktury (baza wystawia refaktury kilka dni po niej), {@code buyerStore}: sklep firmy z adresu dostawy,
 * {@code otherStore}: inny niż sklep dostawy. {@code summary}: ta faktura jak w wierszu Faktur KSeF.
 */
public record InvoiceCandidate(UUID id, String invoiceNumber, LocalDate issueDate, String sellerName,
        String sellerNip, BigDecimal netAmount, BigDecimal grossAmount, boolean correction, boolean numberMatches,
        LocalDate takenBy, boolean entered, String baseSupplierInvoice, LocalDate supplyDate, String buyerStore,
        boolean otherStore, KsefInvoiceSummary summary) {
}
