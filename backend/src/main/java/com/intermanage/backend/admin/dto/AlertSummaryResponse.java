package com.intermanage.backend.admin.dto;

import java.time.Instant;

/** Licznik do menu panelu: otwarte alerty, w tym poważne, i kiedy ostatnio sprawdzano reguły. */
public record AlertSummaryResponse(long open, long openHigh, Instant lastCheckAt, boolean enabled) {
}
