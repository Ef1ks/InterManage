package com.intermanage.backend.bakery.dto;

import java.time.Instant;
import java.util.UUID;

/** Dostawca z ostatnich weryfikacji sklepu: skrót na starcie zamiast pustej strony. */
public record BakeryRecentSupplier(UUID id, String name, Instant lastCheckAt, long checkCount) {
}
