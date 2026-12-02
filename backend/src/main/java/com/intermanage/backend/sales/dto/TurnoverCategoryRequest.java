package com.intermanage.backend.sales.dto;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Kategoria pliku obrotów: nazwa kolumny z szablonu i kody nomenklatury (rejon "01", rodzina "0101", podrodzina
 * "010101"). Pusta lista = kolumna zostaje w pliku pusta.
 */
public record TurnoverCategoryRequest(
        @NotBlank(message = "Podaj nazwę kategorii")
        @Size(max = 200, message = "Maksymalnie 200 znaków")
        String name,
        @NotNull(message = "Wybierz nomenklaturę")
        List<@Pattern(regexp = "\\d{2}|\\d{4}|\\d{6}", message = "Kod nomenklatury ma 2, 4 albo 6 cyfr") String>
                nomenclatureCodes) {
}
