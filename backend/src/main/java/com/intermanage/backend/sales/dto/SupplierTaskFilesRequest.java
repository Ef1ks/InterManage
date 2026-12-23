package com.intermanage.backend.sales.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * Pliki dostawców za rok ({@code month} puste) albo jeden jego miesiąc. {@code answers}: odpowiedzi tylko dla tych
 * plików, ważniejsze od zapamiętanych.
 */
public record SupplierTaskFilesRequest(
        @Min(value = 2000, message = "Nieprawidłowy rok") @Max(value = 2100, message = "Nieprawidłowy rok") int year,
        @Min(value = 1, message = "Nieprawidłowy miesiąc") @Max(value = 12, message = "Nieprawidłowy miesiąc") Integer month,
        List<@Valid SupplierTaskAnswerRequest> answers) {
}
