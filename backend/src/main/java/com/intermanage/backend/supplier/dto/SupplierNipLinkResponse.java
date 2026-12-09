package com.intermanage.backend.supplier.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Decyzja firmy o parze NIP-ów: {@code sameSupplier} = połączone, inaczej odrzucone. Nazwy z listy dostawców
 * bieżącego sklepu ({@code null}, gdy sklep nie ma dostawcy z tym NIP-em).
 */
public record SupplierNipLinkResponse(
        UUID id,
        String oldNip,
        String oldName,
        String newNip,
        String newName,
        boolean sameSupplier,
        String createdBy,
        Instant createdAt) {
}
