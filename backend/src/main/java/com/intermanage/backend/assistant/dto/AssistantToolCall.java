package com.intermanage.backend.assistant.dto;

/** Co asystent sprawdził, żeby odpowiedzieć: narzędzie i jego opis po polsku z argumentami (np. okres). */
public record AssistantToolCall(String name, String summary) {
}
