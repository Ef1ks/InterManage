package com.intermanage.backend.sales.dto;

/**
 * Filtr porównania sprzedaży po artykułach: {@code DECLINE} zostawia artykuły, którym spadła sprzedaż (brutto albo netto)
 * albo ilość, {@code GROWTH} te, którym wzrosła. Pozycje nomenklatury sumują wtedy tylko takie artykuły, a pozycja bez
 * żadnego znika, więc rozwinięcie grupy prowadzi prosto do nich.
 */
public enum ComparisonChange {
    ALL,
    DECLINE,
    GROWTH
}
