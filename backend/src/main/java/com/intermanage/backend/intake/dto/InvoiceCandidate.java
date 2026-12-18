package com.intermanage.backend.intake.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Faktura KSeF do ręcznego przypięcia do dostawy. {@code takenBy}: data innej dostawy, która ją ma (wtedy przypiąć
 * się nie da); {@code entered}: już wprowadzona w sklepie (przypięta zablokuje drugie wprowadzenie).
 */
public record InvoiceCandidate(UUID id, String invoiceNumber, LocalDate issueDate, String sellerName,
        String sellerNip, BigDecimal netAmount, BigDecimal grossAmount, boolean correction, boolean numberMatches,
        LocalDate takenBy, boolean entered, String baseSupplierInvoice) {
}
