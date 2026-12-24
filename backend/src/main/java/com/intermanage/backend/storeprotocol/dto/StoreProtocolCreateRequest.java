package com.intermanage.backend.storeprotocol.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.store.entity.ProtocolKind;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** „Tak, wprowadź” przy propozycji asystenta: artykuły i ilości takie, jakie osoba widziała. */
public record StoreProtocolCreateRequest(
        UUID proposalId,
        @NotNull(message = "Podaj rodzaj protokołu") ProtocolKind kind,
        @Min(value = 0, message = "Liczba kopii od 0 do 9") @Max(value = 9, message = "Liczba kopii od 0 do 9") int copies,
        @NotEmpty(message = "Protokół nie ma pozycji")
        @Size(max = 200, message = "Protokół może mieć najwyżej 200 pozycji") List<@Valid Item> items) {

    public record Item(
            @NotBlank(message = "Podaj artykuł") @Size(max = 14, message = "Kod ma najwyżej 14 cyfr") String code,
            @NotNull(message = "Podaj ilość")
            @DecimalMin(value = "0", inclusive = false, message = "Ilość musi być większa od zera")
            @Digits(integer = 5, fraction = 3, message = "Ilość: najwyżej 5 cyfr i 3 miejsca po przecinku")
            BigDecimal quantity) {
    }
}
