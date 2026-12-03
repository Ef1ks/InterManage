package com.intermanage.backend.mea.dto;

import java.time.Instant;
import java.util.UUID;

/** Wczytanie historii z eMEA: dopisane zamówienia, pominięte (już były), nieprawidłowe, kartony i zakres dat wysyłki. */
public record MeaEmeaImportResponse(
        UUID id,
        String fileName,
        int orders,
        int skipped,
        int invalid,
        int colis,
        Instant firstSentAt,
        Instant lastSentAt,
        String importedBy,
        Instant importedAt) {
}
