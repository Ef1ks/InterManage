package com.intermanage.backend.plucard.dto;

import com.intermanage.backend.plucard.entity.PluCardField;

import java.util.Set;
import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * „Tak, załóż” pod propozycją kodu PLU z asystenta: artykuł i teksty Karty PLU z odczytu etykiety (puste = pole
 * w Mercalys bez zmian; serwis czyści je jak w Karcie PLU ze zdjęcia). {@code shelfLifeDays}: termin spożycia z
 * rodzaju towaru (ser 4, wędlina 10), puste = bez zmian. {@code replace}: kod PLU, który już jest,
 * usunąć i założyć od nowa (puste = nie). {@code remove}: tylko usunąć kod PLU, bez nowego. {@code clear}: pola Karty
 * PLU do wyczyszczenia. {@code textsOnly}: z karty artykułu, zmienić wolno tylko Kartę PLU, która już jest (artykuł bez
 * kodu PLU to błąd, a nie nowy kod).
 */
public record PluCodeCreateRequest(
        UUID proposalId,
        @NotBlank(message = "Podaj artykuł") @Size(max = 13, message = "ITM8 ma najwyżej 13 cyfr") String itm8,
        @Size(max = 3000, message = "Skład jest za długi") String composition,
        @Size(max = 500, message = "Producent jest za długi") String producer,
        @Size(max = 500, message = "Przechowywanie jest za długie") String storage,
        @Min(value = 1, message = "Termin spożycia to 1-999 dni")
        @Max(value = 999, message = "Termin spożycia to 1-999 dni") Integer shelfLifeDays,
        Boolean replace,
        Boolean remove,
        Set<PluCardField> clear,
        Boolean textsOnly) {

    public PluCodeCreateRequest(UUID proposalId, String itm8, String composition, String producer, String storage,
            Integer shelfLifeDays, Boolean replace) {
        this(proposalId, itm8, composition, producer, storage, shelfLifeDays, replace, null, null, null);
    }
}
