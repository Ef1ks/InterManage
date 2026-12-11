package com.intermanage.backend.auth.dto;

import jakarta.validation.constraints.NotNull;

/** Pasek i licznik nowych wersji programów z „Do pobrania” (Moje konto). */
public record DownloadNotificationsRequest(@NotNull(message = "Podaj, czy pokazywać powiadomienia") Boolean enabled) {
}
