package com.intermanage.backend.sales.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * Do którego zadania doliczyć zakup dostawcy (NIP) w nomenklaturze spoza jego rejonów z listy; bez numeru i zadania =
 * nie liczyć. Wspólna dla sklepów; usunięcie to znacznik.
 */
@Entity
@Table(name = "supplier_task_answers")
public class SupplierTaskAnswer {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(nullable = false, length = 10, updatable = false)
    private String nip;

    @Column(name = "supplier_name", nullable = false, length = 200, updatable = false)
    private String supplierName;

    /** Rejon, rodzina (rejon w kilku zadaniach dostawcy) albo {@code ""} = linie bez nomenklatury. */
    @Column(nullable = false, length = 4, updatable = false)
    private String code;

    @Column(name = "supplier_number", length = 20, updatable = false)
    private String supplierNumber;

    @Column(name = "task_name", length = 200, updatable = false)
    private String taskName;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "deleted_by")
    private AppUser deletedBy;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected SupplierTaskAnswer() {
    }

    public SupplierTaskAnswer(String nip, String supplierName, String code, String supplierNumber, String taskName,
            AppUser createdBy) {
        this.nip = nip;
        this.supplierName = supplierName;
        this.code = code;
        this.supplierNumber = supplierNumber;
        this.taskName = taskName;
        this.createdBy = createdBy;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public void markDeleted(AppUser by) {
        deletedAt = Instant.now();
        deletedBy = by;
    }

    public void restore() {
        deletedAt = null;
        deletedBy = null;
    }

    public UUID getId() {
        return id;
    }

    public String getNip() {
        return nip;
    }

    public String getSupplierName() {
        return supplierName;
    }

    public String getCode() {
        return code;
    }

    public String getSupplierNumber() {
        return supplierNumber;
    }

    public String getTaskName() {
        return taskName;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
