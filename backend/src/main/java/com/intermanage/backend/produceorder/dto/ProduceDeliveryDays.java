package com.intermanage.backend.produceorder.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;

/** Wyjątki sklepu od stałych dostaw warzyw (wtorek, czwartek, sobota). */
public record ProduceDeliveryDays(List<Day> exceptions) {

    /** {@code delivers}: dodatkowa dostawa, inaczej stała dostawa odwołana. */
    public record Day(UUID id, LocalDate day, boolean delivers) {
    }

    /** Stały dzień dostawy zostaje odwołany, każdy inny dostaje dodatkową dostawę. */
    public record Add(@NotNull(message = "Podaj dzień") LocalDate day) {
    }
}
