package com.intermanage.backend.supplier.dto;

import java.util.List;

/** Propozycje zmiany NIP-u w sklepie i decyzje firmy (połączone i odrzucone pary). */
public record SupplierNipChanges(
        List<SupplierNipSuggestion> suggestions,
        List<SupplierNipLinkResponse> decisions) {
}
