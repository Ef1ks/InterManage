package com.intermanage.backend.bakery.dto;

import com.intermanage.backend.bakery.entity.BakeryReturnSettlement;

/** Wyjątek jednego WZ: jak rozliczono jego zwrot ({@code null} = według dnia tygodnia z ustawień dostawcy). */
public record BakeryWzReturnRequest(BakeryReturnSettlement settlement) {
}
