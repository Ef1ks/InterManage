package com.intermanage.backend.assistant.dto;

import jakarta.validation.constraints.NotNull;

/** „Nie” na pytanie nad polem tekstu ({@code answered} = true) albo jego cofnięcie. */
public record AssistantAnsweredRequest(@NotNull(message = "Podaj pytanie") AssistantQuestionKind kind,
        boolean answered) {
}
