package com.intermanage.backend.newarticle.dto;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Kartoteka do założenia. {@code weighed}: towar na wagę, serwer nadaje mu wolny kod 24 ({@code ean} się nie liczy)
 * i zakłada kod PLU w sekcji wagi. {@code depositCode}: kod z listy opakowań zwrotnych, pusty = bez kaucji.
 * {@code calculationId}: nowy wyrób z kalkulatora cen, zawsze z kodem PLU (na wagę
 * albo na sztuki, zależnie od kalkulacji).
 */
public record NewArticleRequest(
        UUID proposalId,
        UUID calculationId,
        @Size(max = 20) String ean,
        @NotBlank(message = "Podaj nazwę") @Size(max = 30, message = "Nazwa może mieć najwyżej 30 znaków") String name,
        @Size(max = 100, message = "Marka może mieć najwyżej 100 znaków") String brand,
        @NotNull(message = "Wybierz jednostkę")
        @Pattern(regexp = "szt\\.|kg|L", message = "Jednostka to szt., kg albo L") String unit,
        @NotNull(message = "Podaj masę albo objętość") @DecimalMin(value = "0.001", message = "Podaj liczbę większą od 0")
        @Digits(integer = 6, fraction = 3, message = "Najwyżej 3 miejsca po przecinku") BigDecimal netContent,
        @NotNull(message = "Wybierz podrodzinę")
        @Pattern(regexp = "\\d{6}", message = "Wybierz podrodzinę") String subfamilyCode,
        @NotNull(message = "Wybierz stawkę VAT") BigDecimal vatPercent,
        @NotNull(message = "Podaj cenę zakupu netto") @DecimalMin(value = "0.01", message = "Podaj cenę zakupu netto")
        @Digits(integer = 8, fraction = 4, message = "Nieprawidłowa cena zakupu") BigDecimal purchasePrice,
        @NotNull(message = "Podaj cenę sprzedaży") @DecimalMin(value = "0.01", message = "Podaj cenę sprzedaży")
        @Digits(integer = 8, fraction = 2, message = "Cena sprzedaży: najwyżej 2 miejsca po przecinku")
        BigDecimal salePrice,
        @NotNull(message = "Wybierz dostawcę") UUID supplierId,
        @Min(1) @Max(999) Short depositCode,
        boolean weighed,
        @Pattern(regexp = "[12]", message = "Sekcja wagi to 1 albo 2") String pluSection,
        @Pattern(regexp = "\\d{1,2}", message = "Format etykiety to 1-2 cyfry") String labelFormat,
        @Min(value = 1, message = "Termin spożycia: co najmniej 1 dzień")
        @Max(value = 999, message = "Termin spożycia: najwyżej 999 dni") Integer shelfLifeDays) {

    @AssertTrue(message = "Podaj sekcję wagi i format etykiety")
    public boolean isPluComplete() {
        return !weighed || pluSection != null && labelFormat != null;
    }
}
