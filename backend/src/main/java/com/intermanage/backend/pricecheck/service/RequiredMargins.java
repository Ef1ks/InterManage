package com.intermanage.backend.pricecheck.service;

import java.math.BigDecimal;
import java.util.Map;

import com.intermanage.backend.dataentry.service.SupplierMarginService;

/**
 * Marża wymagana w raportach marży: najpierw stała marża dostawcy ({@link SupplierMarginService}: wyjątek na
 * podrodzinie, rodzinie albo rejonie, potem domyślna dostawcy), a gdy dostawca jej nie ma, marża wymagana na
 * nomenklaturze (podrodzina, rodzina, rejon). Tak samo jak cena sugerowana we Wprowadzaniu danych.
 *
 * @param suppliers stałe marże po kodzie dostawcy
 * @param nomenclature marże wymagane po kodzie nomenklatury
 */
record RequiredMargins(Map<String, SupplierMarginService.Margins> suppliers, Map<String, BigDecimal> nomenclature) {

    /** Marża wymagana artykułu dostawcy {@code supplierCode}; {@code null}, gdy nie ma ani jednej, ani drugiej. */
    BigDecimal of(String supplierCode, String nomenclatureCode) {
        SupplierMarginService.Margins supplier = supplierCode == null ? null : suppliers.get(supplierCode);
        BigDecimal margin = supplier == null ? null : supplier.forCode(nomenclatureCode);
        return margin != null ? margin : LowMarginService.requiredMargin(nomenclatureCode, nomenclature);
    }

    /** {@code true}, gdy sklep nie ma ani marż wymaganych na nomenklaturze, ani stałych marż dostawców. */
    boolean isEmpty() {
        return suppliers.isEmpty() && nomenclature.isEmpty();
    }
}
