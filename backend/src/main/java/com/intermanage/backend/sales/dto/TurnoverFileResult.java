package com.intermanage.backend.sales.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Uzupełniony plik obrotów z dostawcami ({@code content} w Base64) i podsumowanie: miesiąc ("2026-11"), liczba
 * dostawców w pliku i uzupełnionych, dostawcy spoza listy dostawców sklepu, kolumny bez przypisanej nomenklatury,
 * powtórzone NIP-y (uzupełniony tylko pierwszy wiersz), suma wpisanych kwot i zakup dostawców z pliku spoza kategorii.
 * {@code repeated}: zakup dostawcy przy kodzie nomenklatury, który jest w kilku kategoriach z kolumną w pliku; gdzie
 * trafi, decyduje użytkownik ({@code chosen}), a {@code needsChoice} = któryś czeka na decyzję (kwota stoi wtedy we
 * wszystkich tych kolumnach, plik nie jest gotowy).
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
        BigDecimal uncategorized,
        List<Repeated> repeated,
        boolean needsChoice) {

    /** {@code key}: NIP|kod, do odesłania z wyborem ({@code choice=key=id,id}). */
    public record Repeated(String key, String supplier, String code, BigDecimal amount, List<Option> categories,
            List<UUID> chosen) {
    }

    public record Option(UUID id, String name) {
    }
}
