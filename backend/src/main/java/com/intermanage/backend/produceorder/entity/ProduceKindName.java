package com.intermanage.backend.produceorder.entity;

import java.time.Instant;

import org.springframework.data.domain.Persistable;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

/**
 * Nazwa artykułu z kartoteki i jej rodzaj. Po nazwie, bo ITM8 wraca do obiegu i w innym sklepie bywa innym towarem.
 * Bez rodzaju = to nie warzywo ani owoc (np. doniczka w tej samej rodzinie nomenklatury).
 */
@Entity
@Table(name = "produce_kind_names")
public class ProduceKindName implements Persistable<String> {

    @Id
    @Column(name = "name_key", length = 255)
    private String nameKey;

    @Column(name = "sample_name", nullable = false, length = 255, updatable = false)
    private String sampleName;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "kind_id")
    private ProduceKind kind;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "edited_by")
    private AppUser editedBy;

    @Column(name = "edited_at")
    private Instant editedAt;

    @Transient
    private boolean fresh;

    protected ProduceKindName() {
    }

    public ProduceKindName(String nameKey, String sampleName, ProduceKind kind) {
        this.nameKey = nameKey;
        this.sampleName = sampleName;
        this.kind = kind;
        this.createdAt = Instant.now();
        this.fresh = true;
    }

    public void move(ProduceKind kind, AppUser user) {
        this.kind = kind;
        this.editedBy = user;
        this.editedAt = Instant.now();
    }

    @Override
    public String getId() {
        return nameKey;
    }

    /** Klucz nadajemy sami, więc bez tego zapis każdej nowej nazwy zaczynałby się od zapytania. */
    @Override
    public boolean isNew() {
        return fresh;
    }

    @PostLoad
    @PostPersist
    void saved() {
        fresh = false;
    }

    public String getNameKey() {
        return nameKey;
    }

    public String getSampleName() {
        return sampleName;
    }

    public ProduceKind getKind() {
        return kind;
    }
}
