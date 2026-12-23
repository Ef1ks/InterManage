package com.intermanage.backend.stocktransfer.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * „Tak, przenieś” pod propozycjami asystenta: ilości takie, jakie osoba widziała. {@code print} puste = bez wydruku
 * danych transakcji.
 */
public record StockTransferCreateRequest(
        @NotEmpty(message = "Podaj artykuły")
        @Size(max = 20, message = "Naraz można przenieść stan najwyżej 20 par artykułów") List<@Valid Item> items,
        Boolean print) {

    public record Item(
            UUID proposalId,
            @NotBlank(message = "Podaj artykuł") @Size(max = 14, message = "Kod ma najwyżej 14 cyfr") String from,
            @NotNull(message = "Podaj ilość") BigDecimal fromQuantity,
            @NotBlank(message = "Podaj artykuł") @Size(max = 14, message = "Kod ma najwyżej 14 cyfr") String to,
            @NotNull(message = "Podaj ilość") BigDecimal toQuantity) {
    }
}
