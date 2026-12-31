package com.intermanage.backend.chat.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Chwila, od której aplikacja pisze o sprawach na czacie (jeden wiersz z V346). */
@Entity
@Table(name = "chat_notice_start")
public class ChatNoticeStart {

    @Id
    @Column(name = "started_at")
    private Instant startedAt;

    protected ChatNoticeStart() {
    }

    public Instant getStartedAt() {
        return startedAt;
    }
}
