package com.intermanage.backend.meat.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Tabela wprowadzania danych przeniesiona do przyjęcia w Zakupie mięsa: faktura KSeF (jeśli z niej), dostawca
 * dokumentu z tabeli, numer, data i pozycje z artykułem (ITM8) już dopasowanym w tabeli.
 */
public record MeatEntryDraftRequest(
        UUID ksefInvoiceId,
        UUID supplierId,
        @Size(max = 300) String sellerName,
        @Size(max = 20) String sellerNip,
        @Size(max = 100, message = "Numer dokumentu do 100 znaków") String documentNumber,
        LocalDate documentDate,
        @NotEmpty(message = "Tabela nie ma pozycji") @Size(max = 500, message = "Najwyżej 500 pozycji")
        List<@Valid Line> lines) {

    public record Line(
            @NotBlank(message = "Pozycja bez nazwy") @Size(max = 1000) String name,
            @Size(max = 50) String code,
            @NotNull(message = "Pozycja bez ceny") @DecimalMin(value = "0.01", message = "Cena musi być większa od zera")
            @Digits(integer = 8, fraction = 4, message = "Nieprawidłowa cena") BigDecimal unitPrice,
            @Size(max = 20) String itm8) {
    }
}
