package com.intermanage.backend.intake.dto;

import java.math.BigDecimal;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Akceptacja podglądu: zmiany człowieka w pozycjach (po {@code no}); pozycje bez wpisu zostają jak w podglądzie.
 * Każda zmiana liczy się do trafności automatu dla dostawcy. {@code name} i {@code brand} tylko dla nowego artykułu;
 * {@code depositCode} 0 = bez kaucji. {@code sameArticle}: człowiek potwierdził, że nowy EAN to artykuł z kartoteki
 * wskazany przez AI (bez tego taka pozycja nie przejdzie; nie liczy się jako zmiana).
 * {@code kitchen}: przełącznik „Na kuchnię”, zapamiętany dla kodu EAN u dostawcy.
 */
public record EntryAcceptRequest(@NotNull @Size(max = 2000) List<@Valid LineEdit> lines) {

    public record LineEdit(
            int no,
            @DecimalMin(value = "0.01", message = "Cena sprzedaży musi być większa od zera") BigDecimal salePrice,
            @Size(max = 6) String subfamilyCode,
            @Min(1) @Max(1000) Integer packSize,
            @Size(max = 30, message = "Nazwa ma najwyżej 30 znaków") String name,
            @Size(max = 100) String brand,
            @Min(0) @Max(999) Short depositCode,
            Boolean sameArticle,
            Boolean kitchen) {
    }
}
