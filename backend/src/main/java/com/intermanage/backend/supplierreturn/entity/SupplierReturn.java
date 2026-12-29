package com.intermanage.backend.supplierreturn.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.supplier.entity.Supplier;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Zwrot do dostawcy: artykuły do oddania, stan rozliczenia i dokumenty: bony dostawy, z którymi towar przyjechał, i
 * bony korekt z raportu dokumentów ({@link SupplierReturnDocument}, po kilka) oraz korekty z KSeF
 * ({@link SupplierReturnInvoice}, też po kilka). Zmiany dokumentów i
 * stanu zapisuje historia ({@link SupplierReturnEvent}); usunięcie to znacznik.
 */
@Entity
@Table(name = "supplier_returns")
public class SupplierReturn {

    public enum Source {
        COLLECTOR, PROTOCOLS
    }

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "supplier_id")
    private Supplier supplier;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SupplierReturnStatus status = SupplierReturnStatus.NEW;

    /** Stan ustawiła aplikacja z korekt; ustawionego ręcznie nie zmienia sam odczyt. */
    @Column(name = "status_automatic", nullable = false)
    private boolean statusAutomatic;

    /** Stan sprzed automatycznego, do którego zwrot wraca po odpięciu wszystkich korekt. */
    @Enumerated(EnumType.STRING)
    @Column(name = "previous_status")
    private SupplierReturnStatus previousStatus;

    /** Do przeliczenia przy odczycie: rozliczony przed sprawdzaniem ilości albo korekta bez pobranego XML-a. */
    @Column(nullable = false)
    private boolean recheck;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Source source;

    private String note;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "deleted_by")
    private AppUser deletedBy;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected SupplierReturn() {
    }

    public SupplierReturn(UUID storeId, Source source, Supplier supplier, String note, AppUser createdBy) {
        this.storeId = storeId;
        this.source = source;
        this.supplier = supplier;
        this.note = note;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    /** Stan wybrany przez osobę. */
    public void setStatus(SupplierReturnStatus status) {
        this.status = status;
        statusAutomatic = false;
        previousStatus = null;
        recheck = false;
        touch();
    }

    /** Stan z ilości na korektach. */
    public void settle(SupplierReturnStatus status) {
        if (!statusAutomatic) {
            previousStatus = this.status;
            statusAutomatic = true;
        }
        this.status = status;
        touch();
    }

    /** Po odpięciu wszystkich korekt: stan sprzed rozliczania. */
    public void unsettle() {
        setStatus(previousStatus == null ? SupplierReturnStatus.IN_PROGRESS : previousStatus);
    }

    public void setRecheck(boolean recheck) {
        this.recheck = recheck;
    }

    public void setSupplier(Supplier supplier) {
        this.supplier = supplier;
        touch();
    }

    public void setNote(String note) {
        this.note = note;
        touch();
    }

    public void markDeleted(AppUser by) {
        deletedAt = Instant.now();
        deletedBy = by;
    }

    public void restore() {
        deletedAt = null;
        deletedBy = null;
    }

    /** Zmiana poza polami zwrotu (np. podpięty bon). */
    public void touch() {
        updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public Supplier getSupplier() {
        return supplier;
    }

    public SupplierReturnStatus getStatus() {
        return status;
    }

    public boolean isStatusAutomatic() {
        return statusAutomatic;
    }

    public boolean isRecheck() {
        return recheck;
    }

    public Source getSource() {
        return source;
    }

    public String getNote() {
        return note;
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
