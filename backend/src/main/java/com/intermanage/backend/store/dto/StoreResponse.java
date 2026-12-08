package com.intermanage.backend.store.dto;

import java.time.Instant;
import java.util.UUID;

public record StoreResponse(
        UUID id,
        String number,
        String name,
        String address,
        String nip,
        boolean active,
        boolean testMode,
        /** Ilu pracowników ma przypisany sklep (właściciele widzą wszystkie sklepy i nie są liczeni). */
        long userCount,
        Instant createdAt) {
}
