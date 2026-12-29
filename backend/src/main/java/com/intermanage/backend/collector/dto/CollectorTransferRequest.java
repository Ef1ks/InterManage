package com.intermanage.backend.collector.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * MM z list kolektora: dla którego sklepu i ile kopii wydruku. {@code documentId}: to MM, która jest już w Mercalys,
 * {@code separate}: mimo podobnej w Mercalys to nowa.
 */
public record CollectorTransferRequest(
        @NotEmpty(message = "Wybierz listę") @Size(max = 50, message = "Najwyżej 50 list naraz") List<UUID> ids,
        @NotNull(message = "Wybierz sklep, dla którego jest MM") UUID storeId, @Min(0) @Max(9) int copies,
        UUID documentId, Boolean separate) {
}
