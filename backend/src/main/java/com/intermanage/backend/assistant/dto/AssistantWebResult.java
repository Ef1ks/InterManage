package com.intermanage.backend.assistant.dto;

import java.util.List;

/**
 * Informacja z internetu przy odpowiedzi, pokazywana osobno od danych sklepu i bez zmian (warunki Google).
 * {@code subject}: szukane hasło albo adres strony. {@code suggestions}: gotowy HTML podpowiedzi wyszukiwania Google,
 * który trzeba pokazać razem z tekstem; {@code null} przy odczycie strony.
 */
public record AssistantWebResult(Kind kind, String subject, String text, List<Source> sources, String suggestions) {

    public enum Kind {
        SEARCH, PAGE
    }

    public record Source(String url, String title) {
    }
}
