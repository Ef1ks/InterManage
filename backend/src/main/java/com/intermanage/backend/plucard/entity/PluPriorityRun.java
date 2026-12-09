package com.intermanage.backend.plucard.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.store.entity.Store;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Zlecone założenie kodu PLU na EAN-ie priorytetowym artykułu (V249); cofnięcie to znacznik. */
@Entity
@Table(name = "plu_priority_runs")
public class PluPriorityRun {

    /** Nazwy trafiają do bazy. */
    public enum Source {
        /** Makro do schowka albo na komputer sklepu, zlecone przez osobę. */
        MACRO,
        /** Oznaczone jako zrobione ręcznie. */
        MANUAL,
        /** Makro zlecone przez serwer po aktualizacji danych (bez osoby). */
        AGENT
    }

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id", nullable = false, updatable = false)
    private Store store;

    @Column(nullable = false, updatable = false)
    private String itm8;

    @Column(updatable = false)
    private String ean;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Source source;

    /** Makro na komputerze sklepu, które to robi (puste = makro ze schowka albo ręcznie). */
    @Column(name = "job_id", updatable = false)
    private UUID jobId;

    /** Dlaczego makro pominęło artykuł. */
    @Column(length = 300)
    private String failure;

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

    protected PluPriorityRun() {
    }

    public PluPriorityRun(Store store, String itm8, String ean, Source source, UUID jobId, AppUser by) {
        this.store = store;
        this.itm8 = itm8;
        this.ean = ean;
        this.source = source;
        this.jobId = jobId;
        this.createdBy = by;
        this.createdAt = Instant.now();
    }

    public void fail(String reason) {
        failure = reason.length() > 300 ? reason.substring(0, 300) : reason;
    }

    /** {@code by} puste: makro nie doszło do tego artykułu. */
    public void delete(AppUser by) {
        if (deletedAt == null) {
            deletedAt = Instant.now();
            deletedBy = by;
        }
    }

    public void restore() {
        deletedAt = null;
        deletedBy = null;
    }

    /** Makro nie doszło do tego artykułu (bez pominięcia i bez cofnięcia przez człowieka). */
    public boolean droppedByMacro() {
        return deletedAt != null && deletedBy == null && failure == null;
    }

    /** To samo zlecenie w makrze wznowionym od pierwszego nieskończonego artykułu. */
    public PluPriorityRun forJob(UUID resumedJobId, AppUser by) {
        return new PluPriorityRun(store, itm8, ean, source, resumedJobId, by);
    }

    public UUID getId() {
        return id;
    }

    public String getItm8() {
        return itm8;
    }

    public Source getSource() {
        return source;
    }

    public String getFailure() {
        return failure;
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
