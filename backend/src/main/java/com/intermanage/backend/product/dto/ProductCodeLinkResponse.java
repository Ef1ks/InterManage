package com.intermanage.backend.product.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Kod do dopięcia. {@code status}: WAITING (czeka na dopięcie w Mercalys) albo DONE (kod jest przy artykule
 * w multikodach lub kartotece albo oznaczono go jako dopięty ręcznie). {@code confirmed}: potwierdziły to dane sklepu.
 */
public record ProductCodeLinkResponse(UUID id, String itm8, String name, String ean, Status status,
        boolean confirmed, String createdBy, Instant createdAt, Instant doneAt) {

    public enum Status {
        WAITING, DONE
    }
}
