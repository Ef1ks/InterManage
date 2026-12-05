package com.intermanage.backend.admin.dto;

import java.time.Instant;
import java.util.List;

/**
 * Nowe wpisy logu backendu. {@code nextId}: od tego id pytać następnym razem; {@code startedAt}: start backendu, więc
 * panel wie, że po restarcie ogon zaczął się od nowa.
 */
public record LogTailResponse(List<Entry> entries, long nextId, Instant startedAt) {

    public record Entry(long id, Instant at, String level, String logger, String thread, String message,
            String stack, String storeId, String userId) {
    }
}
