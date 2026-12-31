package com.intermanage.backend.chat.entity;

import java.util.UUID;

import org.springframework.data.domain.Persistable;

import com.intermanage.backend.store.entity.Store;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

/** Wiadomość o sprawach jednego sklepu; same sprawy są w {@code chat_notice_items}. */
@Entity
@Table(name = "chat_notice_messages")
public class ChatNoticeMessage implements Persistable<UUID> {

    @Id
    @Column(name = "message_id")
    private UUID messageId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "store_id", nullable = false, updatable = false)
    private Store store;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 30)
    private ChatNoticeKind kind;

    @Transient
    private boolean created;

    protected ChatNoticeMessage() {
    }

    public ChatNoticeMessage(UUID messageId, Store store, ChatNoticeKind kind) {
        this.messageId = messageId;
        this.store = store;
        this.kind = kind;
        this.created = true;
    }

    @Override
    public UUID getId() {
        return messageId;
    }

    @Override
    public boolean isNew() {
        return created;
    }

    public UUID getMessageId() {
        return messageId;
    }

    public Store getStore() {
        return store;
    }

    public ChatNoticeKind getKind() {
        return kind;
    }
}
