package com.intermanage.backend.auth.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * Drugi krok logowania (po poprawnym haśle) albo potwierdzenie adresu przy włączaniu kodów na e-mail. Token kroku
 * dostaje klient, kod z maila idzie na adres konta; w bazie oba tylko jako SHA-256. Najwyżej {@link #MAX_ATTEMPTS}
 * prób, potem trzeba zacząć od hasła.
 */
@Entity
@Table(name = "user_two_factor_challenges")
public class TwoFactorChallenge {

    public static final int MAX_ATTEMPTS = 5;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private TwoFactorPurpose purpose;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10, updatable = false)
    private TwoFactorMethod method;

    @Column(name = "token_hash", length = 64, updatable = false)
    private String tokenHash;

    @Column(name = "code_hash", length = 64)
    private String codeHash;

    @Column(name = "remember_me", nullable = false, updatable = false)
    private boolean rememberMe;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected TwoFactorChallenge() {
    }

    public TwoFactorChallenge(UUID userId, TwoFactorPurpose purpose, TwoFactorMethod method, String tokenHash,
            boolean rememberMe, Instant expiresAt) {
        this.userId = userId;
        this.purpose = purpose;
        this.method = method;
        this.tokenHash = tokenHash;
        this.rememberMe = rememberMe;
        this.expiresAt = expiresAt;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public boolean isOpen(Instant now) {
        return completedAt == null && attempts < MAX_ATTEMPTS && now.isBefore(expiresAt);
    }

    /** Nowy kod z maila (pierwszy albo „Wyślij ponownie”): poprzedni przestaje działać. */
    public void newCode(String codeHash, Instant expiresAt) {
        this.codeHash = codeHash;
        this.expiresAt = expiresAt;
    }

    public void failed() {
        attempts++;
    }

    public void complete(Instant now) {
        completedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public TwoFactorPurpose getPurpose() {
        return purpose;
    }

    public TwoFactorMethod getMethod() {
        return method;
    }

    public String getCodeHash() {
        return codeHash;
    }

    public boolean isRememberMe() {
        return rememberMe;
    }

    public int getAttempts() {
        return attempts;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
