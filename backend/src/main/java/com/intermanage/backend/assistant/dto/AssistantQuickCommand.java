package com.intermanage.backend.assistant.dto;

/**
 * Szybkie polecenie asystenta: osoba klika, podaje kod i dostaje wynik albo propozycję z „Tak”. Liczy je serwer tymi
 * samymi narzędziami co odpowiedzi modelu, ale bez pytania modelu, więc nic nie kosztuje.
 */
public enum AssistantQuickCommand {
    /** Cena, stan, marża i karta artykułu. */
    ARTICLE,
    /** Sprzedaż z ostatnich 30 dni sprzedaży. */
    SALES,
    /** Ostatnie dostawy. */
    PURCHASES,
    /** Kod z opakowania się nie czyta: do którego artykułu należy i dopięcie. */
    LINK,
    /** Usunięcie kodu EAN z artykułu; jedyny kod to pytanie o usunięcie artykułu. */
    DELETE_CODE,
    /** Kody przeceny 30, 50 i 70%. */
    PROMO_CODES,
    /** Kod PLU wagi. */
    PLU,
    /** Zmiana ceny zwykłej (Kierownik i wyżej). */
    PRICE,
    /** Promocja od dziś do podanego dnia (Kierownik i wyżej). */
    PROMOTION,
    /** Artykuł nie przechodzi przez kasę albo czyta się na sztuki zamiast na wagę. */
    SALE_FIX,
    /** Zablokowanie sprzedaży na kasach. */
    BLOCK
}
