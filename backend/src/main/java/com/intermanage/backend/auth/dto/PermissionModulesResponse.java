package com.intermanage.backend.auth.dto;

import java.util.List;

/** Moduły, które czekają na decyzję właściciela, i rangi sklepów (po stałym kluczu), którym można je dać. */
public record PermissionModulesResponse(List<PermissionCategoryResponse> pending, List<Rank> ranks) {

    /** {@code storeCount}: w ilu sklepach jest ta ranga. */
    public record Rank(String key, String name, long storeCount) {
    }
}
