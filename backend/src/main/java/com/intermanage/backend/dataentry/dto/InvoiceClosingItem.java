package com.intermanage.backend.dataentry.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Faktura w kolejce do zamknięcia; {@code generatedAt}: poszła już do skryptu, {@code newArticlesPending}: zapisano do
 * niej nowe artykuły, a nikt nie potwierdził, że je wprowadził.
 */
public record InvoiceClosingItem(UUID id, String supplierCode, String documentNumber, String supplierName,
        LocalDate documentDate, BigDecimal netValue, Instant createdAt, Instant generatedAt,
        boolean newArticlesPending) {
}
