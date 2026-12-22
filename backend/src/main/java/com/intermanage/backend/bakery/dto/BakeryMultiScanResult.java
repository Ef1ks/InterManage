package com.intermanage.backend.bakery.dto;

import java.util.List;
import java.util.UUID;

/**
 * Skan kilku WZ rozdzielony na dokumenty: weryfikacja po odczycie, każdy dokument z kafelkiem, do którego trafił
 * ({@code created}: nowy kafelek, bo numeru nie było), i strony, których model nie przypisał do żadnego WZ.
 */
public record BakeryMultiScanResult(BakeryCheckResponse check, List<Part> parts, List<Integer> skippedPages) {

    public record Part(UUID wzId, String number, List<Integer> pages, boolean created, int lines, int unmatched) {
    }
}
