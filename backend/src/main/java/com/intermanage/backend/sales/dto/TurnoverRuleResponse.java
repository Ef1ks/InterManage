package com.intermanage.backend.sales.dto;

import java.time.LocalDate;
import java.util.UUID;

import com.intermanage.backend.sales.entity.TurnoverRuleSource;

/**
 * Odpowiedź pliku obrotów: dostawca + kod nomenklatury ({@code ""} = bez nomenklatury) idzie do kolumny
 * {@code categoryId} albo, gdy {@code null}, nie jest liczony.
 */
public record TurnoverRuleResponse(UUID id, String nip, String supplierName, String code, UUID categoryId,
        TurnoverRuleSource source, LocalDate sourceMonth) {
}
