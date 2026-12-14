package com.intermanage.backend.produce.entity;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * Jedna dostawa w Kontroli cen zakupów świeżych (V258): dokument z bazy albo faktura wprowadzona plikiem XML. Pierwsza zmiana ceny
 * ({@code firstChangeAt}) odlicza {@link #UNCHANGED_KEPT}, po których niezmienione pozycje znikają z tabeli.
 */
@Entity
@Table(name = "produce_batches")
public class ProduceBatch {

    /** Tyle po pierwszej zmianie ceny w dostawie zostają w tabeli pozycje bez zmiany. */
    public static final Duration UNCHANGED_KEPT = Duration.ofHours(2);

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10, updatable = false)
    private ProduceSource source;

    @Column(name = "base_delivery_id", updatable = false)
    private UUID baseDeliveryId;

    @Column(name = "xml_export_id", updatable = false)
    private UUID xmlExportId;

    @Column(name = "supplier_id", updatable = false)
    private UUID supplierId;

    @Column(name = "supplier_name", length = 300, updatable = false)
    private String supplierName;

    @Column(name = "document_number", length = 100, updatable = false)
    private String documentNumber;

    @Column(name = "document_date", updatable = false)
    private LocalDate documentDate;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "first_change_at")
    private Instant firstChangeAt;

    /** Cała dostawa zaakceptowana (ceny w porządku): znika z tabeli, „Przywróć” ją cofa (V264). */
    @Column(name = "accepted_at")
    private Instant acceptedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "accepted_by")
    private AppUser acceptedBy;

    /**
     * Faktura dostawcy „z faktur” z Przyjęcia dostaw (piekarnia): wszystkie artykuły, nie tylko warzywa i mięso z lady
     * (V272), więc tabela nie chowa ich po nomenklaturze.
     */
    @Column(name = "all_articles", nullable = false)
    private boolean allArticles;

    protected ProduceBatch() {
    }

    /** Partia z wszystkimi artykułami faktury (dostawca „z faktur”). */
    public ProduceBatch withAllArticles(boolean allArticles) {
        this.allArticles = allArticles;
        return this;
    }

    public boolean isAllArticles() {
        return allArticles;
    }

    public ProduceBatch(UUID storeId, ProduceSource source, UUID baseDeliveryId, UUID xmlExportId, UUID supplierId,
            String supplierName, String documentNumber, LocalDate documentDate, AppUser createdBy) {
        this.storeId = storeId;
        this.source = source;
        this.baseDeliveryId = baseDeliveryId;
        this.xmlExportId = xmlExportId;
        this.supplierId = supplierId;
        this.supplierName = cut(supplierName, 300);
        this.documentNumber = cut(documentNumber, 100);
        this.documentDate = documentDate;
        this.createdBy = createdBy;
    }

    @PrePersist
    void prePersist() {
        createdAt = Instant.now();
    }

    /** Zmiana ceny w tej dostawie: pierwsza zaczyna odliczanie do zniknięcia niezmienionych pozycji. */
    public void priceChanged(Instant at) {
        if (firstChangeAt == null) {
            firstChangeAt = at;
        }
    }

    /** Niezmienione pozycje są jeszcze w tabeli (dostawa niezaakceptowana i nie minęły 2 h od pierwszej zmiany). */
    public boolean keepsUnchanged(Instant now) {
        return acceptedAt == null && (firstChangeAt == null || firstChangeAt.plus(UNCHANGED_KEPT).isAfter(now));
    }

    /** Akceptacja całej dostawy: pozostałe pozycje zostają w obecnej cenie i znikają z tabeli. */
    public void accept(AppUser user, Instant at) {
        if (acceptedAt == null) {
            acceptedAt = at;
            acceptedBy = user;
        }
    }

    /** Cofnięcie akceptacji: dostawa wraca do tabeli. */
    public void restore() {
        acceptedAt = null;
        acceptedBy = null;
    }

    public boolean isAccepted() {
        return acceptedAt != null;
    }

    private static String cut(String value, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String stripped = value.strip();
        return stripped.length() > max ? stripped.substring(0, max) : stripped;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public ProduceSource getSource() {
        return source;
    }

    public UUID getBaseDeliveryId() {
        return baseDeliveryId;
    }

    public UUID getXmlExportId() {
        return xmlExportId;
    }

    public UUID getSupplierId() {
        return supplierId;
    }

    public String getSupplierName() {
        return supplierName;
    }

    public String getDocumentNumber() {
        return documentNumber;
    }

    public LocalDate getDocumentDate() {
        return documentDate;
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getFirstChangeAt() {
        return firstChangeAt;
    }
}
