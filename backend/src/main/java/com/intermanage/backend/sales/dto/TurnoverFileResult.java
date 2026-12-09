package com.intermanage.backend.sales.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Uzupełniony plik obrotów z dostawcami ({@code content} w Base64) i podsumowanie: miesiąc ("2026-11"), liczba
 * dostawców w pliku i uzupełnionych, dostawcy spoza listy dostawców sklepu, kolumny bez nomenklatury i odpowiedzi,
 * powtórzone NIP-y (uzupełniony tylko pierwszy wiersz), suma wpisanych kwot i zakup dostawców z pliku spoza kolumn.
 * {@code columns}: kolumny pliku z kategoriami (do wyboru w pytaniach). {@code questions}: zakup dostawców w nomenklaturze, o którą
 * trzeba zapytać; {@code needsChoice} = któreś nie ma odpowiedzi (kwota stoi wtedy w podpowiedzi, plik nie jest gotowy).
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
        List<Option> columns,
        List<Question> questions,
        boolean needsChoice) {

    /**
     * Zakup dostawcy w nomenklaturze do rozstrzygnięcia: {@code code} to kod kategorii z Ustawień albo rejon linii bez
     * kategorii ("" = bez nomenklatury), {@code codeName} jego nazwa. {@code key}: NIP|kod
     * do odesłania ({@code answer=key=idKategorii|skip}); {@code usual}: kolumny, w których dostawca zwykle kupuje;
     * {@code suggestion}: podpowiedź (id kategorii, "skip" albo {@code null}, gdy kod jest w kilku kolumnach);
     * {@code answer}: odpowiedź z żądania.
     */
    public record Question(String key, String nip, String supplier, String code, String codeName,
            BigDecimal amount, List<String> usual, String suggestion, String answer) {

        public Question(String key, String nip, String supplier, String code, String codeName, BigDecimal amount,
                List<String> usual, String suggestion) {
            this(key, nip, supplier, code, codeName, amount, usual, suggestion, null);
        }

        public Question withAnswer(String chosen) {
            return new Question(key, nip, supplier, code, codeName, amount, usual, suggestion, chosen);
        }
    }

    public record Option(UUID id, String name) {
    }
}
