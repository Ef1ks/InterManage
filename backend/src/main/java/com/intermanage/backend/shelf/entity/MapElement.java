package com.intermanage.backend.shelf.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Element mapy sklepu w centymetrach: położenie lewego górnego rogu przed obrotem, długość (oś x) i szerokość (oś y),
 * obrót wokół środka. Id nadaje przeglądarka (kreator zapisuje cały układ naraz), usunięcie to znacznik.
 */
@Entity
@Table(name = "shelf_map_elements")
public class MapElement {

    @Id
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private MapElementKind kind;

    @Column(nullable = false, length = 60)
    private String name;

    @Column(nullable = false)
    private int x;

    @Column(nullable = false)
    private int y;

    @Column(nullable = false)
    private int length;

    @Column(nullable = false)
    private int width;

    @Column(nullable = false)
    private int rotation;

    @Column(name = "shelf_count", nullable = false)
    private int shelfCount;

    @Column(length = 7)
    private String color;

    /** Kod do naklejenia na regał albo paletę (R + 6 cyfr); alejki i strefy go nie mają. */
    @Column(updatable = false, length = 12)
    private String code;

    @Column(name = "aisle_id")
    private UUID aisleId;

    @Column(name = "segment_id")
    private UUID segmentId;

    @Column(name = "route_order", nullable = false)
    private int routeOrder;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "deleted_by")
    private UUID deletedBy;

    protected MapElement() {
    }

    public MapElement(UUID id, UUID storeId, MapElementKind kind, String code, UUID createdBy) {
        this.id = id;
        this.code = code;
        this.storeId = storeId;
        this.kind = kind;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
        this.updatedAt = createdAt;
    }

    public void place(String name, int x, int y, int length, int width, int rotation, int shelfCount, String color,
            UUID aisleId, UUID segmentId, int routeOrder) {
        this.name = name;
        this.x = x;
        this.y = y;
        this.length = length;
        this.width = width;
        this.rotation = rotation;
        this.shelfCount = shelfCount;
        this.color = color;
        this.aisleId = aisleId;
        this.segmentId = segmentId;
        this.routeOrder = routeOrder;
        this.updatedAt = Instant.now();
    }

    /** Nowe miejsce na mapie bez zmiany wymiarów (zamiana miejscami z innym elementem). */
    public void moveTo(int x, int y, int rotation, UUID aisleId, UUID segmentId, int routeOrder) {
        this.x = x;
        this.y = y;
        this.rotation = rotation;
        this.aisleId = aisleId;
        this.segmentId = segmentId;
        this.routeOrder = routeOrder;
        this.updatedAt = Instant.now();
    }

    public void delete(Instant at, UUID userId) {
        deletedAt = at;
        deletedBy = userId;
    }

    public void restore() {
        deletedAt = null;
        deletedBy = null;
        updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public MapElementKind getKind() {
        return kind;
    }

    public String getName() {
        return name;
    }

    public int getX() {
        return x;
    }

    public int getY() {
        return y;
    }

    public int getLength() {
        return length;
    }

    public int getWidth() {
        return width;
    }

    public int getRotation() {
        return rotation;
    }

    public int getShelfCount() {
        return shelfCount;
    }

    public String getCode() {
        return code;
    }

    public String getColor() {
        return color;
    }

    public UUID getAisleId() {
        return aisleId;
    }

    public UUID getSegmentId() {
        return segmentId;
    }

    public int getRouteOrder() {
        return routeOrder;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
