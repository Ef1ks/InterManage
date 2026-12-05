package com.intermanage.backend.admin.dto;

import java.time.Instant;
import java.util.UUID;

/** Żądanie do API w logach panelu. */
public record RequestLogResponse(UUID id, Instant occurredAt, String method, String path, int status, int durationMs,
        String ip, UUID userId, String username, UUID storeId, String userAgent, String query, String body) {
}
