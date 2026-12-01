package com.intermanage.backend.chat.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Motyw (tło) rozmowy wybrany przez konto. Wiersz nadpisywany, bo to sam wygląd. */
@Entity
@Table(name = "chat_themes")
public class ChatTheme {

    /** Tła do wyboru; kolory ma front (jasny i ciemny motyw aplikacji). Nazwa stałej trafia do bazy. */
    public enum Kind {
        DEFAULT, SAND, MINT, SKY, LAVENDER, ROSE, PEACH, SLATE, DOODLE
    }

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "conversation_id", nullable = false, updatable = false)
    private UUID conversationId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Kind theme;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ChatTheme() {
    }

    public ChatTheme(UUID userId, UUID conversationId, Kind theme) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.conversationId = conversationId;
        change(theme);
    }

    public void change(Kind theme) {
        this.theme = theme;
        this.updatedAt = Instant.now();
    }

    public Kind getTheme() {
        return theme;
    }
}
