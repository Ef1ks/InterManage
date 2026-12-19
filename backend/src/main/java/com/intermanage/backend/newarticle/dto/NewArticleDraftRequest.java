package com.intermanage.backend.newarticle.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Co wiadomo o towarze (z rozmowy z asystentem): z tego serwer wypełnia formularz kartoteki. {@code calculationId}: nowy
 * wyrób z kalkulatora cen, cena zakupu (koszt 1 kg), sprzedaży i VAT są z kalkulacji.
 */
public record NewArticleDraftRequest(
        @Size(max = 20) String ean,
        @NotBlank(message = "Podaj nazwę towaru") @Size(max = 200) String name,
        @Size(max = 100) String brand,
        @Size(max = 100) String size,
        boolean weighed,
        boolean deposit,
        UUID calculationId) {
}
