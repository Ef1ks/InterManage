package com.intermanage.backend.collector.dto;

import java.time.Instant;
import java.util.UUID;

/** Wysłany dziennik kolektora (Kolektory, Urządzenia), bez treści. */
public record CollectorLogResponse(UUID id, String programVersion, int sizeBytes, Instant uploadedAt) {
}
