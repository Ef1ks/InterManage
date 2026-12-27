package com.intermanage.backend.assistant.dto;

import java.util.UUID;

/** Plik przy pytaniu, którego aplikacja nie pokazuje jako zdjęcia ani skanu PDF: Excel, Word, CSV, zdjęcie HEIC. */
public record AssistantFile(UUID id, String name) {
}
