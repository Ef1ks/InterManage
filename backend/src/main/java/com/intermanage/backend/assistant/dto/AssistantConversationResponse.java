package com.intermanage.backend.assistant.dto;

import java.util.List;
import java.util.UUID;

/** Cała rozmowa z wiadomościami po kolei. */
public record AssistantConversationResponse(UUID id, String title, List<AssistantMessageResponse> messages) {
}
