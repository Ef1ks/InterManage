package com.intermanage.backend.shelf.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Półka regału albo część palety; numer od 1 (od dołu), powstaje z liczby półek elementu. */
@Entity
@Table(name = "shelf_shelves")
public class Shelf {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "element_id", nullable = false, updatable = false)
    private UUID elementId;

    @Column(nullable = false, updatable = false)
    private int position;

    /** Kod do naklejenia na półkę (P + 6 cyfr). */
    @Column(updatable = false, length = 12)
    private String code;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected Shelf() {
    }

    public Shelf(UUID elementId, int position, String code) {
        this.elementId = elementId;
        this.code = code;
        this.position = position;
        this.createdAt = Instant.now();
    }

    public void delete(Instant at) {
        deletedAt = at;
    }

    public void restore() {
        deletedAt = null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getElementId() {
        return elementId;
    }

    public String getCode() {
        return code;
    }

    public int getPosition() {
        return position;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
