package com.intermanage.backend.assistant.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Pytanie do asystenta; bez {@code conversationId} zaczyna nową rozmowę. Z {@code requestId} (numer z telefonu) wynik
 * da się odebrać po zerwanym połączeniu.
 */
public record AssistantAskRequest(
        @NotBlank(message = "Wpisz pytanie") @Size(max = 3500, message = "Pytanie może mieć najwyżej 3500 znaków")
        String question,
        UUID conversationId,
        UUID requestId) {
}
