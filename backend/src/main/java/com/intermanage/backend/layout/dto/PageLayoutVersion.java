package com.intermanage.backend.layout.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Zapisana wersja wyglądu. {@code stores} = sklepy objęte zapisem, {@code activeStores} = te, w których obowiązuje
 * (tylko w nich da się ją cofnąć).
 */
public record PageLayoutVersion(UUID id, Instant savedAt, String savedBy, boolean allStores, boolean undone,
        List<String> stores, List<UUID> activeStores, PageLayoutContent content) {
}
