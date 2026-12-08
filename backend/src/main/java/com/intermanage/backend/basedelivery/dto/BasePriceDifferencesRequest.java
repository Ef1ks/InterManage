package com.intermanage.backend.basedelivery.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Wydruk różnic cen weryfikacji (warzywa, mięso pakowane): wiersze tabeli wprowadzania danych z bonu bazy, każdy z
 * aktualną ceną sprzedaży z kartoteki i ceną sugerowaną (cena dla klienta z bonu, C_Publi).
 */
public record BasePriceDifferencesRequest(
        @Size(max = 40) String number,
        LocalDate date,
        @Size(max = 120) String title,
        @NotEmpty @Size(max = 5000) List<@Valid @NotNull Line> lines) {

    public record Line(
            @Size(max = 20) String itm8,
            @Size(max = 20) String ean,
            @Size(max = 200) String name,
            @Size(max = 100) String brand,
            @NotNull @DecimalMin("0") BigDecimal purchasePrice,
            @NotNull @DecimalMin("0") BigDecimal vatRate,
            @NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal salePrice,
            @NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal suggestedPrice) {
    }
}
