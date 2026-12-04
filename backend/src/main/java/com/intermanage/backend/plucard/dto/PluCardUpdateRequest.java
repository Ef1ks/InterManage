package com.intermanage.backend.plucard.dto;

import java.util.UUID;

import com.intermanage.backend.plucard.entity.PluProductType;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Potwierdzenie z telefonu: artykuł i (poprawione) teksty; serwer czyści je i przycina do limitów wagi. */
public record PluCardUpdateRequest(
        @NotNull(message = "Wybierz artykuł") UUID productId,
        @Size(max = 2000, message = "Skład jest za długi") String composition,
        @Size(max = 500, message = "Producent jest za długi") String producer,
        @Size(max = 500, message = "Przechowywanie jest za długie") String storage,
        @NotNull(message = "Wybierz rodzaj towaru") PluProductType productType) {
}
