package com.intermanage.backend.mea.dto;

import java.time.LocalDateTime;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Porcja zamówień odczytanych przez przeglądarkę z mea.db eMEA. {@code sentAt}: chwila wysyłki z eMEA
 * ({@code gazetki.data_sent}, czas sklepu, z mikrosekundami jak w eMEA), {@code lines}: każda pozycja formularza
 * w kolejności eMEA, ITM8 promocyjny ({@code kodMEA}) i kartony R1-R4 (brak rozrzutu = 0).
 */
public record MeaEmeaOrdersRequest(@NotNull @Size(max = 500) List<@Valid Order> orders) {

    public record Order(@NotNull @Size(max = 10) String number, @NotNull LocalDateTime sentAt,
            @NotNull @Size(max = 2000) List<@Valid Line> lines) {
    }

    public record Line(@NotNull @Size(max = 13) String itm8, @NotNull @Size(max = 4) List<Integer> colis) {
    }
}
