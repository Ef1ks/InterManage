package com.intermanage.backend.market.dto;

import java.time.LocalDate;
import java.util.List;

import com.intermanage.backend.market.entity.MarketReport;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

/** Dni do pobrania z Marketu; {@code again}: także te, które już są (np. po poprawce w Markecie). */
public record MarketDaysRequest(@NotEmpty(message = "Zaznacz raport") List<@NotNull MarketReport> reports,
        @NotNull(message = "Podaj początek") LocalDate from, @NotNull(message = "Podaj koniec") LocalDate to,
        boolean again) {
}
