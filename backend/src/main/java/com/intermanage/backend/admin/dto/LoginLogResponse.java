package com.intermanage.backend.admin.dto;

import java.time.Instant;
import java.util.UUID;

import com.intermanage.backend.admin.entity.LoginChannel;
import com.intermanage.backend.admin.entity.LoginResult;

/** Próba logowania w logach panelu. */
public record LoginLogResponse(UUID id, Instant occurredAt, LoginChannel channel, LoginResult result, String username,
        UUID userId, String ip, String userAgent) {
}
