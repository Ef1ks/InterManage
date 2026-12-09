package com.intermanage.backend.sales.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/** Odpowiedzi z okna pliku obrotów do zapamiętania. */
public record TurnoverRulesRequest(@NotNull List<@Valid TurnoverRuleRequest> answers) {
}
