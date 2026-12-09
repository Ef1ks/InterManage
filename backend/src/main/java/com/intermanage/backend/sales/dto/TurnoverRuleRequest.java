package com.intermanage.backend.sales.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Odpowiedź z okna pliku obrotów; {@code categoryId} {@code null} = nie liczyć. */
public record TurnoverRuleRequest(
        @NotNull @Pattern(regexp = "\\d{10}", message = "NIP ma 10 cyfr") String nip,
        @NotNull @Size(max = 200) String supplierName,
        @NotNull @Pattern(regexp = "|\\d{2}|\\d{4}|\\d{6}", message = "Kod nomenklatury ma 2, 4 albo 6 cyfr") String code,
        UUID categoryId) {
}
