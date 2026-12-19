package com.intermanage.backend.assistant.dto;

import java.util.List;

/** Pytanie asystenta z odpowiedziami do kliknięcia nad polem tekstu; kliknięta idzie jako zwykła wiadomość. */
public record AssistantChoice(String question, List<String> options) {
}
