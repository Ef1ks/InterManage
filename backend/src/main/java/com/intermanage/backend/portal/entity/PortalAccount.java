package com.intermanage.backend.portal.entity;

import java.time.Instant;
import java.util.UUID;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

/**
 * Logowanie sklepu do stron WWW portalu (konto {@code pdv_<nr>}); hasło zaszyfrowane
 * {@link com.intermanage.backend.common.component.SecretCipher}, nigdy nie wraca do przeglądarki. Jeden wiersz na sklep.
 */
@Entity
@Table(name = "portal_accounts")
public class PortalAccount {

    @Id
    @Column(name = "store_id")
    private UUID storeId;

    @Column(nullable = false)
    private String login;

    @Column(nullable = false)
    private String password;

    /** Osobne konto sklepu w SOWA (zamówienia warzyw); puste = sklep nie pobiera zapowiedzi gazetki warzyw. */
    @Column(name = "sowa_login")
    private String sowaLogin;

    @Column(name = "sowa_password")
    private String sowaPassword;

    @Column(nullable = false)
    private boolean enabled;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by")
    private AppUser updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PortalAccount() {
    }

    public PortalAccount(UUID storeId) {
        this.storeId = storeId;
    }

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }

    /** Pusty {@code encryptedPassword} zostawia dotychczasowe hasło. */
    public void update(String login, String encryptedPassword, boolean enabled, AppUser by) {
        this.login = login;
        if (encryptedPassword != null) {
            this.password = encryptedPassword;
        }
        this.enabled = enabled;
        this.updatedBy = by;
    }

    /** Pusty {@code encryptedPassword} zostawia dotychczasowe hasło, a {@code login} równy {@code null} usuwa konto SOWA. */
    public void updateSowa(String login, String encryptedPassword) {
        this.sowaLogin = login;
        if (login == null) {
            this.sowaPassword = null;
        } else if (encryptedPassword != null) {
            this.sowaPassword = encryptedPassword;
        }
    }

    public boolean hasSowa() {
        return sowaLogin != null && sowaPassword != null;
    }

    public String getSowaLogin() {
        return sowaLogin;
    }

    public String getSowaPassword() {
        return sowaPassword;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getLogin() {
        return login;
    }

    public String getPassword() {
        return password;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public AppUser getUpdatedBy() {
        return updatedBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
