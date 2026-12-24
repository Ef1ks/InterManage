package com.intermanage.backend.chat.entity;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Wiadomość przypięta w rozmowie dla wszystkich do {@code expiresAt}. Odpięcie to znacznik. */
@Entity
@Table(name = "chat_message_pins")
public class ChatMessagePin {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "conversation_id", nullable = false, updatable = false)
    private UUID conversationId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "message_id", nullable = false, updatable = false)
    private ChatMessage message;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "pinned_by", updatable = false)
    private AppUser pinnedBy;

    @Column(name = "pinned_at", nullable = false, updatable = false)
    private Instant pinnedAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "unpinned_by")
    private AppUser unpinnedBy;

    @Column(name = "unpinned_at")
    private Instant unpinnedAt;

    protected ChatMessagePin() {
    }

    public ChatMessagePin(ChatMessage message, AppUser pinnedBy, Duration duration) {
        this.conversationId = message.getConversation().getId();
        this.message = message;
        this.pinnedBy = pinnedBy;
        this.pinnedAt = Instant.now();
        this.expiresAt = pinnedAt.plus(duration);
    }

    public void unpin(AppUser user) {
        unpinnedAt = Instant.now();
        unpinnedBy = user;
    }

    public UUID getId() {
        return id;
    }

    public UUID getConversationId() {
        return conversationId;
    }

    public ChatMessage getMessage() {
        return message;
    }

    public AppUser getPinnedBy() {
        return pinnedBy;
    }

    public Instant getPinnedAt() {
        return pinnedAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public boolean expired() {
        return !expiresAt.isAfter(Instant.now());
    }
}
