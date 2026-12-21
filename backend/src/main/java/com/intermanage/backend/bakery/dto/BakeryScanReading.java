package com.intermanage.backend.bakery.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * Odczyt skanu WZ: pozycje zostają przy skanie (do późniejszego przypięcia artykułu), a ilości to propozycja do
 * wpisania w tabelę, zapisywana dopiero jak wpis ręczny.
 */
public record BakeryScanReading(String number, LocalDate deliveryDate, List<BakeryScanLine> lines) {
}
