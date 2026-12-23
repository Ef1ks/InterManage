package com.intermanage.backend.salefix.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

/** „Tak, popraw” pod naprawą kart z asystenta; co wpisać na kartę, serwis liczy od nowa. */
public record SaleFixCreateRequest(
        @NotEmpty(message = "Podaj artykuły") @Size(max = 20, message = "Naraz można poprawić najwyżej 20 kart")
        List<@Valid Item> items) {

    /**
     * {@code weighed}: na wagę ({@code null} = według kartoteki), {@code vatPercent}: stawka podana przez osobę,
     * {@code unblock}: osoba potwierdziła zdjęcie blokady, {@code tillScale}: towar z kodem 24 waży kasjer,
     * {@code block}: tylko zablokować sprzedaż (Przejście na kasy 1); puste = nie.
     */
    public record Item(
            UUID proposalId,
            @NotBlank(message = "Podaj artykuł") @Size(max = 14, message = "Kod ma najwyżej 14 cyfr") String code,
            Boolean weighed,
            Integer vatPercent,
            Boolean unblock,
            Boolean tillScale,
            Boolean block) {
    }
}
