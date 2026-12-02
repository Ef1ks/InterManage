package com.intermanage.backend.sales.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Uzupełniony plik obrotów z dostawcami ({@code content} w Base64) i podsumowanie: miesiąc ("2026-11"), liczba
 * dostawców w pliku i uzupełnionych, dostawcy spoza listy dostawców sklepu, kolumny bez przypisanej nomenklatury,
 * powtórzone NIP-y (uzupełniony tylko pierwszy wiersz), suma wpisanych kwot i zakup dostawców z pliku spoza kategorii.
 */
public record TurnoverFileResult(
        String fileName,
        String content,
        String month,
        int suppliers,
        int filledSuppliers,
        List<String> missingSuppliers,
        List<String> unmappedColumns,
        List<String> duplicateSuppliers,
        BigDecimal total,
        BigDecimal uncategorized) {
}
