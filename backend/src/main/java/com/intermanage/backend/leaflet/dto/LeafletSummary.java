package com.intermanage.backend.leaflet.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Wgrana gazetka na liście do otwarcia. {@code fromPortal}: pobrana z portalu przez agenta sklepu, {@code fresh}: z
 * portalu i jeszcze nieotwarta przez kogoś z {@code DATA_ENTRY:EDIT}.
 */
public record LeafletSummary(
        UUID id,
        int year,
        int week,
        String fileName,
        int lineCount,
        Instant uploadedAt,
        String uploadedBy,
        boolean fromPortal,
        boolean fresh) {
}
