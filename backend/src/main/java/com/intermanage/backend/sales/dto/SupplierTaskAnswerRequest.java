package com.intermanage.backend.sales.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Odpowiedź z okna; {@code supplierNumber} i {@code taskName} {@code null} = nie liczyć. */
public record SupplierTaskAnswerRequest(
        @NotNull @Pattern(regexp = "\\d{10}", message = "NIP ma 10 cyfr") String nip,
        @NotNull @Size(max = 200) String supplierName,
        @NotNull @Pattern(regexp = "|\\d{2}|\\d{4}", message = "Kod nomenklatury ma 2 albo 4 cyfry") String code,
        @Size(max = 20) String supplierNumber,
        @Size(max = 200) String taskName) {

    @AssertTrue(message = "Wybierz zadanie albo „Nie liczyć”")
    boolean isTargetComplete() {
        return (supplierNumber == null) == (taskName == null);
    }
}
