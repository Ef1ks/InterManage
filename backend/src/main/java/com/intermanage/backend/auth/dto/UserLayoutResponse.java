package com.intermanage.backend.auth.dto;

import java.time.Instant;

/** Układ ekranu konta: JSON układu albo {@code null} (domyślny). */
public record UserLayoutResponse(String layoutKey, String data, Instant updatedAt) {
}
