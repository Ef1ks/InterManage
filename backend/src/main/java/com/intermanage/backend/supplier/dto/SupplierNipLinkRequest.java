package com.intermanage.backend.supplier.dto;

import jakarta.validation.constraints.NotBlank;

/** Decyzja o propozycji: {@code sameSupplier} = to ten sam dostawca pod nowym NIP-em, inaczej różne firmy. */
public record SupplierNipLinkRequest(
        @NotBlank String oldNip,
        @NotBlank String newNip,
        boolean sameSupplier) {
}
