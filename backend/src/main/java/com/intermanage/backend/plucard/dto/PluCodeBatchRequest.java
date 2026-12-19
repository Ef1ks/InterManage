package com.intermanage.backend.plucard.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

/** Kody PLU kilku artykułów zatwierdzone jednym „Tak”: wspólne makra i ceny na kasy raz, na końcu. */
public record PluCodeBatchRequest(
        @NotEmpty(message = "Podaj artykuły")
        @Size(max = 50, message = "Naraz można założyć najwyżej 50 kodów PLU")
        List<@Valid PluCodeCreateRequest> items) {
}
