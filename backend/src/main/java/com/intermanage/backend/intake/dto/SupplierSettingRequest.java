package com.intermanage.backend.intake.dto;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;

/** Ustawienia dostawcy; {@code marginAlert} pusty = próg sklepu. */
public record SupplierSettingRequest(Boolean fresh, UUID assigneeId,
        @DecimalMin(value = "0", message = "Najmniej 0%") @DecimalMax(value = "90", message = "Najwyżej 90%")
        BigDecimal marginAlert,
        Boolean autoEntry) {
}
