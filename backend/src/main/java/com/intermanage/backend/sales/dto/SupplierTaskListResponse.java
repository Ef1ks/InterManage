package com.intermanage.backend.sales.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Obowiązująca lista zadań dostawców. {@code skipped}: wiersze pominięte przy wgrywaniu, z powodem (tylko w odpowiedzi
 * na wgranie, inaczej puste).
 */
public record SupplierTaskListResponse(UUID id, String fileName, Instant createdAt, List<Row> rows,
        List<String> skipped) {

    public record Row(String regionCode, String taskName, String supplierNumber, String supplierName, String nip) {
    }
}
