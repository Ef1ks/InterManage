package com.intermanage.backend.sales.dto;

import java.util.UUID;

/** Zapamiętana odpowiedź; {@code supplierNumber} i {@code taskName} {@code null} = nie liczyć. */
public record SupplierTaskAnswerResponse(UUID id, String nip, String supplierName, String code, String supplierNumber,
        String taskName) {
}
