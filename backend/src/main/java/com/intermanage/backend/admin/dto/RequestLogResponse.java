package com.intermanage.backend.admin.dto;

import java.time.Instant;
import java.util.UUID;

import com.intermanage.backend.admin.entity.RequestOrigin;

/**
 * Żądanie do API w logach panelu. {@code description}: obszar i czynność ({@code null}, gdy ścieżki nie ma w opisach),
 * {@code origin}: osoba albo automat ({@code null}, gdy program tego nie podał).
 */
public record RequestLogResponse(UUID id, Instant occurredAt, String method, String path, int status, int durationMs,
        String ip, UUID userId, String username, UUID storeId, String userAgent, String query, String body,
        RequestLogDescription description, RequestOrigin origin) {
}
