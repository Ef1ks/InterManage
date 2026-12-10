package com.intermanage.backend.plucard.dto;

import java.util.UUID;

import com.intermanage.backend.plucard.entity.PluProductType;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Potwierdzenie z telefonu: artykuł i (poprawione) teksty; serwer czyści je i przycina do limitów wagi. */
public record PluCardUpdateRequest(
        @NotNull(message = "Wybierz artykuł") UUID productId,
        @Size(max = 2000, message = "Skład jest za długi") String composition,
        @Size(max = 500, message = "Producent jest za długi") String producer,
        @Size(max = 500, message = "Przechowywanie jest za długie") String storage,
        @NotNull(message = "Wybierz rodzaj towaru") PluProductType productType,
        /** Tylko przy rodzaju „Inne”: termin spożycia w dniach; pusty zostawia termin w Mercalys bez zmian. */
        @Min(value = 1, message = "Termin to co najmniej 1 dzień")
        @Max(value = 999, message = "Termin to najwyżej 999 dni") Integer shelfLifeDays) {
}
