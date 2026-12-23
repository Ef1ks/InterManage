package com.intermanage.backend.sales.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/** Odpowiedzi do zapamiętania dla wszystkich sklepów. */
public record SupplierTaskAnswersRequest(@NotNull List<@Valid SupplierTaskAnswerRequest> answers) {
}
