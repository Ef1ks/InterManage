package com.intermanage.backend.assistant.dto;

import java.time.Instant;
import java.util.UUID;

/** Rozmowa na liście: tytuł (pierwsze pytanie) i kiedy ostatnio pisano. */
public record AssistantConversationSummary(UUID id, String title, Instant updatedAt) {
}
