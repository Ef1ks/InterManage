package com.intermanage.backend.promotion.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

/**
 * „Tak, załóż” pod promocjami i zmianami cen z asystenta (cenę i okres sprawdza serwis). {@code confirmed}: osoba potwierdziła
 * artykuły z ostrzeżeniem (za niska albo nieznana marża, cena nie niższa od zwykłej); bez tego serwer odmawia.
 */
public record PromotionCreateRequest(
        @NotEmpty(message = "Podaj artykuły") @Size(max = 50, message = "Naraz można założyć najwyżej 50 promocji")
        List<@Valid Item> items,
        boolean confirmed) {

    /**
     * {@code dateFrom} pusta = od dziś; {@code dateTo} pusta = zmiana ceny zwykłej od dziś, bez końca.
     * {@code newPurchasePrice}: cena zakupu netto na karcie, tylko przy zmianie ceny; sama, bez {@code price}, też może być.
     */
    public record Item(
            UUID proposalId,
            @NotBlank(message = "Podaj artykuł") @Size(max = 14, message = "Kod ma najwyżej 14 cyfr") String code,
            BigDecimal price,
            LocalDate dateFrom,
            LocalDate dateTo,
            BigDecimal newPurchasePrice) {
    }
}
