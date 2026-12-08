package com.intermanage.backend.store.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/** Sklep (punkt sprzedaży). Numer z systemu Intermarché, np. 10023, jest w nagłówku każdego raportu. */
@Entity
@Table(name = "stores")
public class Store {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(nullable = false, length = 20)
    private String number;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(length = 255)
    private String address;

    /** NIP firmy, do której należy sklep; po nim łączą się sklepy jednej firmy w KSeF. */
    @Column(length = 10)
    private String nip;

    /** Wyłączony sklep znika z wyboru u pracowników, ale zachowuje dane i historię importów. */
    @Column(nullable = false)
    private boolean active = true;

    /** Tryb testowy (przełącznik właściciela): sklep dostaje automatyzacje w budowie, np. przyjęcie dostaw. */
    @Column(name = "test_mode", nullable = false)
    private boolean testMode;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Store() {
    }

    public Store(String number, String name, String address) {
        this.number = number;
        this.name = name;
        this.address = address;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    /** Firma sklepu: NIP, a sklep bez NIP-u jest firmą sam dla siebie. */
    public String companyKey() {
        return nip != null ? nip : "store:" + id;
    }

    public UUID getId() {
        return id;
    }

    public String getNumber() {
        return number;
    }

    /**
     * Czy numer z raportu to ten sklep. Raporty podają numer bez zera wiodącego (9575 dla sklepu 09575), więc zera
     * na początku się nie liczą.
     */
    public boolean hasNumber(String reportNumber) {
        return sameNumber(number, reportNumber);
    }

    /** Dwa numery sklepu bez zer wiodących; pusty nie pasuje do niczego. */
    public static boolean sameNumber(String a, String b) {
        if (a == null || b == null || a.isBlank() || b.isBlank()) {
            return false;
        }
        return a.strip().replaceFirst("^0+", "").equals(b.strip().replaceFirst("^0+", ""));
    }

    public void setNumber(String number) {
        this.number = number;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public String getNip() {
        return nip;
    }

    public void setNip(String nip) {
        this.nip = nip;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public boolean isTestMode() {
        return testMode;
    }

    public void setTestMode(boolean testMode) {
        this.testMode = testMode;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
