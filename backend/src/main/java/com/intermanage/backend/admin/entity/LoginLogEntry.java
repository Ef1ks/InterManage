package com.intermanage.backend.admin.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.Immutable;
import org.springframework.data.domain.Persistable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.intermanage.backend.common.component.UuidV7;

/** Jedna próba logowania (udana albo nie) w logach panelu administratora. Wiersz się nie zmienia. */
@Entity
@Immutable
@Table(name = "admin_logins")
public class LoginLogEntry implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private LoginChannel channel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private LoginResult result;

    @Column(nullable = false, updatable = false, length = 150)
    private String username;

    @Column(name = "user_id", updatable = false)
    private UUID userId;

    @Column(updatable = false, length = 64)
    private String ip;

    @Column(name = "user_agent", updatable = false, length = 300)
    private String userAgent;

    protected LoginLogEntry() {
    }

    public LoginLogEntry(Instant occurredAt, LoginChannel channel, LoginResult result, String username, UUID userId,
            String ip, String userAgent) {
        this.id = UuidV7.at(occurredAt);
        this.occurredAt = occurredAt;
        this.channel = channel;
        this.result = result;
        String name = LogText.cut(username == null ? null : username.strip(), 150);
        this.username = name == null ? "(pusty)" : name;
        this.userId = userId;
        this.ip = LogText.cut(ip, 64);
        this.userAgent = LogText.cut(userAgent, 300);
    }

    @Override
    public UUID getId() {
        return id;
    }

    /** Zawsze nowy: zapis bez SELECT-a przed INSERT-em. */
    @Override
    public boolean isNew() {
        return true;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public LoginChannel getChannel() {
        return channel;
    }

    public LoginResult getResult() {
        return result;
    }

    public String getUsername() {
        return username;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getIp() {
        return ip;
    }

    public String getUserAgent() {
        return userAgent;
    }
}
