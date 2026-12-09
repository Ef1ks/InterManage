package com.intermanage.backend.supplier.dto;

import java.time.LocalDate;
import java.util.UUID;

/** Dostawca w propozycji zmiany NIP-u: dane z listy sklepu i daty pierwszego i ostatniego przyjęcia PZ. */
public record SupplierNipSide(
        UUID supplierId,
        String code,
        String name,
        String nip,
        LocalDate firstDelivery,
        LocalDate lastDelivery) {
}
