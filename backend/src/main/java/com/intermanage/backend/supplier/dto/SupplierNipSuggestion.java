package com.intermanage.backend.supplier.dto;

import java.util.List;

/**
 * Możliwa zmiana NIP-u: podobna nazwa na dwóch kodach z różnymi NIP-ami, stary nie dostarcza od ponad 60 dni, nowy
 * dostarcza. {@code commonWords} to słowa nazwy, po których je dopasowano.
 */
public record SupplierNipSuggestion(
        SupplierNipSide oldSupplier,
        SupplierNipSide newSupplier,
        List<String> commonWords) {
}
