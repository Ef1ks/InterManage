package com.intermanage.backend.sales.dto;

import java.util.List;

/**
 * Odpowiedzi wyliczone z poprawnego pliku z portalu: ilu dostawców się zgodziło i ile odpowiedzi zapisano, dostawcy,
 * których kwot nie udało się złożyć z ich zakupu (np. „X: portal 1 200,00, u nas 1 500,00”; zapytamy o nich przy
 * uzupełnianiu), i kolumny z kwotami, których nie ma wśród kategorii.
 */
public record TurnoverRuleImport(int suppliers, int rules, List<String> unmatched, List<String> unknownColumns) {
}
