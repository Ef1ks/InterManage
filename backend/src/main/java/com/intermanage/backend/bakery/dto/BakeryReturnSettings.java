package com.intermanage.backend.bakery.dto;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;

import com.intermanage.backend.bakery.entity.BakeryReturnSettlement;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Jak dostawca rozlicza zwrot dopisany na WZ, osobno dla każdego dnia tygodnia daty WZ: {@code days} od poniedziałku
 * do niedzieli.
 */
public record BakeryReturnSettings(
        @NotNull @Size(min = 7, max = 7, message = "Ustaw rozliczanie dla każdego dnia tygodnia")
        List<@NotNull BakeryReturnSettlement> days) {

    public static final BakeryReturnSettings DEFAULT =
            new BakeryReturnSettings(Collections.nCopies(7, BakeryReturnSettlement.CORRECTION));

    public BakeryReturnSettlement of(DayOfWeek day) {
        return days.get(day.getValue() - 1);
    }

    /**
     * Rozliczenie WZ: wyjątek ustawiony przy nim, inaczej dzień tygodnia jego daty. WZ bez daty: korekta, gdy wszystkie
     * dni są korektą, inaczej ta faktura.
     */
    public BakeryReturnSettlement of(BakeryReturnSettlement override, LocalDate date) {
        if (override != null) {
            return override;
        }
        if (date != null) {
            return of(date.getDayOfWeek());
        }
        return days.stream().allMatch(day -> day == BakeryReturnSettlement.CORRECTION)
                ? BakeryReturnSettlement.CORRECTION : BakeryReturnSettlement.CURRENT;
    }
}
