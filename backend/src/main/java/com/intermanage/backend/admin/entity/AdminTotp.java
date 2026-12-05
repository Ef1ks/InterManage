package com.intermanage.backend.admin.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/** Sekret TOTP (aplikacja uwierzytelniająca) właściciela do drugiego kroku logowania w panelu administratora. */
@Entity
@Table(name = "admin_totp")
public class AdminTotp {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "secret_encrypted", nullable = false, updatable = false)
    private String secretEncrypted;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "last_step", nullable = false)
    private long lastStep;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected AdminTotp() {
    }

    public AdminTotp(UUID userId, String secretEncrypted) {
        this.userId = userId;
        this.secretEncrypted = secretEncrypted;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public boolean isConfirmed() {
        return confirmedAt != null;
    }

    /** Udany kod: pierwszy potwierdza połączenie aplikacji, każdy zapamiętuje krok, żeby nie zadziałał drugi raz. */
    public void used(long step, Instant now) {
        lastStep = step;
        if (confirmedAt == null) {
            confirmedAt = now;
        }
    }

    public void revoke(Instant now) {
        revokedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getSecretEncrypted() {
        return secretEncrypted;
    }

    public long getLastStep() {
        return lastStep;
    }
}
