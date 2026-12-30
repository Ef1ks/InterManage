package com.intermanage.backend.staff.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

/** {@code departmentId}: tylko ta gałąź; {@code null} = całe drzewo. */
public record StaffTreeOfferRequest(@NotEmpty(message = "Wybierz sklep") List<@NotNull UUID> storeIds,
        UUID departmentId) {
}
