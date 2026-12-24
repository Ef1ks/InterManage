package com.intermanage.backend.chat.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Stan rozmowy na liście konta: przypięta na górze, zarchiwizowana, oznaczona jako nieprzeczytana. Wiersz nadpisywany,
 * bo to sam układ listy.
 */
@Entity
@Table(name = "chat_conversation_states")
public class ChatConversationState {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "conversation_id", nullable = false, updatable = false)
    private UUID conversationId;

    @Column(name = "pinned_at")
    private Instant pinnedAt;

    @Column(name = "archived_at")
    private Instant archivedAt;

    @Column(name = "marked_unread", nullable = false)
    private boolean markedUnread;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ChatConversationState() {
    }

    public ChatConversationState(UUID userId, UUID conversationId) {
        this.userId = userId;
        this.conversationId = conversationId;
        this.updatedAt = Instant.now();
    }

    /** Przypięcie wyjmuje rozmowę z archiwum (jak w WhatsAppie: przypięta stoi na głównej liście). */
    public void pin(boolean pinned) {
        pinnedAt = pinned ? pinnedAt != null ? pinnedAt : Instant.now() : null;
        if (pinned) {
            archivedAt = null;
        }
        updatedAt = Instant.now();
    }

    public void archive(boolean archived) {
        archivedAt = archived ? archivedAt != null ? archivedAt : Instant.now() : null;
        if (archived) {
            pinnedAt = null;
        }
        updatedAt = Instant.now();
    }

    public void markUnread(boolean unread) {
        markedUnread = unread;
        updatedAt = Instant.now();
    }

    public UUID getConversationId() {
        return conversationId;
    }

    public Instant getPinnedAt() {
        return pinnedAt;
    }

    public Instant getArchivedAt() {
        return archivedAt;
    }

    public boolean isMarkedUnread() {
        return markedUnread;
    }
}
