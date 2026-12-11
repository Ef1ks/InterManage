package com.intermanage.backend.portal.dto;

import java.time.Instant;
import java.util.UUID;

import com.intermanage.backend.portal.entity.PortalTaskKind;
import com.intermanage.backend.portal.entity.PortalTaskStatus;

/** Sprawdzenie portalu na liście w Ustawieniach sklepu. */
public record PortalTaskResponse(UUID id, PortalTaskKind kind, PortalTaskStatus status, String reason,
        Instant dueAt, Instant createdAt, Instant startedAt, Instant finishedAt, int pages, int filesNew,
        String message) {
}
