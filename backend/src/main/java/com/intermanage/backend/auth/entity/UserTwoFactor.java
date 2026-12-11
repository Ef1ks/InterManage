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
 * Weryfikacja dwuetapowa konta. Obowiązuje wiersz potwierdzony i bez {@code revokedAt} (najwyżej jeden na konto);
 * niepotwierdzony to włączanie w toku. Wyłączenie i zmiana metody dają znacznik, wiersz zostaje.
 */
@Entity
@Table(name = "user_two_factor")
public class UserTwoFactor {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10, updatable = false)
    private TwoFactorMethod method;

    /** Sekret TOTP zaszyfrowany {@code SecretCipher}; przy kodach na e-mail pusty. */
    @Column(name = "secret_encrypted", updatable = false)
    private String secretEncrypted;

    /** Ostatnio użyty krok TOTP: ten sam kod nie zadziała drugi raz. */
    @Column(name = "last_step", nullable = false)
    private long lastStep;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected UserTwoFactor() {
    }

    public UserTwoFactor(UUID userId, TwoFactorMethod method, String secretEncrypted) {
        this.userId = userId;
        this.method = method;
        this.secretEncrypted = secretEncrypted;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public boolean isConfirmed() {
        return confirmedAt != null;
    }

    public void confirm(Instant now) {
        confirmedAt = now;
    }

    public void usedStep(long step) {
        lastStep = step;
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

    public TwoFactorMethod getMethod() {
        return method;
    }

    public String getSecretEncrypted() {
        return secretEncrypted;
    }

    public long getLastStep() {
        return lastStep;
    }

    public Instant getConfirmedAt() {
        return confirmedAt;
    }
}
