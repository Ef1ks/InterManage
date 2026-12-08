package com.intermanage.backend.dataentry.dto;

import java.math.BigDecimal;

/**
 * Typowa cena zakupu w podrodzinie: mediana ceny zakupu netto jednostki ({@code kg}, {@code L} albo {@code szt.})
 * aktywnych artykułów kartoteki z tym rodzajem sprzedaży i ich liczba. Wprowadzanie danych oznacza nowy artykuł dużo
 * tańszy od niej (np. towar z krótkim terminem kupiony na własną promocję).
 */
public record PriceBenchmark(String subfamilyCode, String unit, BigDecimal median, int articles) {
}
