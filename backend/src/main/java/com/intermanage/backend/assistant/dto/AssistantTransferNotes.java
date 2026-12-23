package com.intermanage.backend.assistant.dto;

import java.util.List;
import java.util.UUID;

import com.intermanage.backend.transfernote.dto.TransferNoteResponse;

/**
 * MM przy odpowiedzi asystenta: szkice i utworzone MM ze stanem na teraz. {@code list}: osoba chce wycofać albo poprawić
 * MM, więc obok rozmowy otwiera się ich lista.
 */
public record AssistantTransferNotes(List<TransferNoteResponse> notes, boolean list) {

    /** Zapis w wiadomości: same id, bo szkic zmienia się po odpowiedzi. */
    public record Stored(List<UUID> notes, boolean list) {
    }
}
