package com.intermanage.backend.market.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Logowanie sklepu do programu kasowego Market; hasło zaszyfrowane
 * {@link com.intermanage.backend.common.component.SecretCipher}, nigdy nie wraca do przeglądarki. Przy okazji licznik
 * makr, które nic nie pobrały: złe hasło nie może iść do Marketu bez końca.
 */
@Entity
@Table(name = "market_accounts")
public class MarketAccount {

    /** Tyle makr z rzędu bez żadnego raportu wstrzymuje automat do jutra. */
    public static final int MAX_FAILURES = 3;

    @Id
    @Column(name = "store_id")
    private UUID storeId;

    @Column(nullable = false)
    private String login;

    @Column(nullable = false)
    private String password;

    @Column(nullable = false)
    private int failures;

    @Column(name = "failed_on")
    private LocalDate failedOn;

    @Column(name = "last_import_at")
    private Instant lastImportAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by")
    private AppUser updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected MarketAccount() {
    }

    public MarketAccount(UUID storeId) {
        this.storeId = storeId;
    }

    /** Pusty {@code encryptedPassword} zostawia dotychczasowe hasło; zapis zdejmuje wstrzymanie automatu. */
    public void update(String login, String encryptedPassword, AppUser by) {
        this.login = login;
        if (encryptedPassword != null) {
            this.password = encryptedPassword;
        }
        this.failures = 0;
        this.failedOn = null;
        this.updatedBy = by;
        this.updatedAt = Instant.now();
    }

    public void imported(Instant now) {
        lastImportAt = now;
        failures = 0;
        failedOn = null;
    }

    /** Makro nic nie pobrało; {@code true}, gdy właśnie teraz automat się wstrzymał. */
    public boolean failed(LocalDate today) {
        failures = today.equals(failedOn) ? failures + 1 : 1;
        failedOn = today;
        return failures == MAX_FAILURES;
    }

    public boolean pausedOn(LocalDate today) {
        return failures >= MAX_FAILURES && today.equals(failedOn);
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

    public Instant getLastImportAt() {
        return lastImportAt;
    }

    public AppUser getUpdatedBy() {
        return updatedBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
