package com.intermanage.backend.layout.entity;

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
import jakarta.persistence.Table;

/** Jeden zapis wyglądu aplikacji. Treść się nie zmienia: poprawka to nowa wersja, a cofnięcie to znacznik. */
@Entity
@Table(name = "page_layouts")
public class PageLayout {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    /** {@code PageLayoutContent} jako JSON. */
    @Column(nullable = false, updatable = false)
    private String content;

    @Column(name = "all_stores", nullable = false, updatable = false)
    private boolean allStores;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "undone_at")
    private Instant undoneAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "undone_by")
    private AppUser undoneBy;

    protected PageLayout() {
    }

    public PageLayout(String content, boolean allStores, AppUser createdBy) {
        this.content = content;
        this.allStores = allStores;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    public void undo(AppUser by) {
        undoneAt = Instant.now();
        undoneBy = by;
    }

    public UUID getId() {
        return id;
    }

    public String getContent() {
        return content;
    }

    public boolean isAllStores() {
        return allStores;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public boolean isUndone() {
        return undoneAt != null;
    }
}
