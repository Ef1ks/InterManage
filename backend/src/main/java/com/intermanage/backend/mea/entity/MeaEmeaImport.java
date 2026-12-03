package com.intermanage.backend.mea.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.store.entity.Store;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Wczytanie historii zamówień z eMEA (plik mea.db sklepu): ile zamówień weszło, ile już było ({@code skipped}), ile
 * nie dało się złożyć w plik V… ({@code invalid}), kartony razem i zakres dat wysyłki. Zamówienia przychodzą porcjami,
 * każda porcja dolicza się do tego samego wczytania.
 */
@Entity
@Table(name = "mea_emea_imports")
public class MeaEmeaImport {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id", nullable = false, updatable = false)
    private Store store;

    @Column(name = "file_name", nullable = false, updatable = false)
    private String fileName;

    @Column(nullable = false)
    private int orders;

    @Column(nullable = false)
    private int skipped;

    @Column(nullable = false)
    private int invalid;

    @Column(nullable = false)
    private int colis;

    @Column(name = "first_sent_at")
    private Instant firstSentAt;

    @Column(name = "last_sent_at")
    private Instant lastSentAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "imported_by", updatable = false)
    private AppUser importedBy;

    @Column(name = "imported_at", nullable = false, updatable = false)
    private Instant importedAt;

    protected MeaEmeaImport() {
    }

    public MeaEmeaImport(Store store, String fileName, AppUser importedBy) {
        String name = fileName == null || fileName.isBlank() ? "mea.db" : fileName.strip();
        this.store = store;
        this.fileName = name.length() > 255 ? name.substring(0, 255) : name;
        this.importedBy = importedBy;
        this.importedAt = Instant.now();
    }

    /** Zamówienie dopisane z tego wczytania. */
    public void added(Instant sentAt, int orderColis) {
        orders++;
        colis += orderColis;
        if (firstSentAt == null || sentAt.isBefore(firstSentAt)) {
            firstSentAt = sentAt;
        }
        if (lastSentAt == null || sentAt.isAfter(lastSentAt)) {
            lastSentAt = sentAt;
        }
    }

    /** Zamówienie było już w aplikacji (wcześniejsze wczytanie tego samego pliku). */
    public void skipped() {
        skipped++;
    }

    /** Zamówienia nie da się złożyć w plik V… (np. kod pozycji spoza ITM8 6…). */
    public void invalid() {
        invalid++;
    }

    public UUID getId() {
        return id;
    }

    public Store getStore() {
        return store;
    }

    public String getFileName() {
        return fileName;
    }

    public int getOrders() {
        return orders;
    }

    public int getSkipped() {
        return skipped;
    }

    public int getInvalid() {
        return invalid;
    }

    public int getColis() {
        return colis;
    }

    public Instant getFirstSentAt() {
        return firstSentAt;
    }

    public Instant getLastSentAt() {
        return lastSentAt;
    }

    public AppUser getImportedBy() {
        return importedBy;
    }

    public Instant getImportedAt() {
        return importedAt;
    }
}
