package com.intermanage.backend.whatsapp.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record WhatsAppSettingsRequest(
        @Size(max = 64, message = "Nieprawidłowa grupa") String groupId,
        @NotNull(message = "Podaj, czy wysyłać powiadomienia") Boolean enabled) {
}
