package com.intermanage.backend.chat.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Sprawa do załatwienia w sklepie, o której aplikacja pisze na czacie. Załatwiona zostaje z tym, kto i kiedy. */
@Entity
@Table(name = "chat_notices")
public class ChatNotice {

    public static final int DETAIL_LENGTH = 500;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 30)
    private ChatNoticeKind kind;

    @Column(name = "subject_id", nullable = false, updatable = false, length = 200)
    private String subjectId;

    @Column(nullable = false, updatable = false, length = 300)
    private String label;

    @Column(updatable = false, length = DETAIL_LENGTH)
    private String detail;

    @Column(nullable = false, updatable = false, length = 300)
    private String url;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "reminded_at")
    private Instant remindedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "resolved_by")
    private AppUser resolvedBy;

    @Column(name = "by_hand", nullable = false)
    private boolean byHand;

    protected ChatNotice() {
    }

    public ChatNotice(UUID storeId, ChatNoticeKind kind, String subjectId, String label, String detail, String url,
            Instant createdAt) {
        this.storeId = storeId;
        this.kind = kind;
        this.subjectId = subjectId;
        this.label = shortened(label, 300);
        this.detail = detail == null || detail.isBlank() ? null : shortened(detail.strip(), DETAIL_LENGTH);
        this.url = url;
        this.createdAt = createdAt;
    }

    private static String shortened(String text, int length) {
        return text.length() <= length ? text : text.substring(0, length - 1) + "…";
    }

    public void sent(Instant at) {
        sentAt = at;
    }

    public void reminded(Instant at) {
        remindedAt = at;
    }

    public void resolve(AppUser by, Instant at) {
        resolvedAt = at;
        resolvedBy = by;
    }

    /** „Oznacz jako zrobione”. */
    public void resolveByHand(AppUser by, Instant at) {
        resolve(by, at);
        byHand = true;
    }

    /** Cofnięte „Oznacz jako zrobione”. */
    public void reopen() {
        resolvedAt = null;
        resolvedBy = null;
        byHand = false;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public ChatNoticeKind getKind() {
        return kind;
    }

    public String getSubjectId() {
        return subjectId;
    }

    public String getLabel() {
        return label;
    }

    public String getDetail() {
        return detail;
    }

    public String getUrl() {
        return url;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getSentAt() {
        return sentAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public AppUser getResolvedBy() {
        return resolvedBy;
    }

    public boolean isByHand() {
        return byHand;
    }
}
