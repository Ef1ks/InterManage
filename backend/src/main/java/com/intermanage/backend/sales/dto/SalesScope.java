package com.intermanage.backend.sales.dto;

/**
 * Jaką część sprzedaży pokazują wiersze porównania: całość, tylko dni promocji artykułów (lista promocji, gazetka
 * sklepu, MEA, cena dnia poniżej zwykłej, jak kafelek „W promocji”) albo całość bez nich.
 */
public enum SalesScope {
    ALL, PROMOTION, REGULAR
}
