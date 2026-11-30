package com.intermanage.backend.meat.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record MeatSupplierNumberRequest(
        @NotNull(message = "Podaj numer") @Min(value = 1, message = "Numer od 1")
        @Max(value = 9999, message = "Numer do 9999") Integer number) {
}
