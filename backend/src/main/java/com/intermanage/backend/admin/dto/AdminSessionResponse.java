package com.intermanage.backend.admin.dto;

import java.util.UUID;

public record AdminSessionResponse(UUID userId, String username) {
}
