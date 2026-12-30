package com.intermanage.backend.intake.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Wybór „Na kuchnię” z podglądu dostawy dla kodu EAN (bez zer wiodących) u dostawcy faktury. {@code kitchen} fałsz =
 * człowiek zdjął oznaczenie i automat go już nie stawia. Zmiana wyboru zostawia stary wiersz ze znacznikiem.
 */
@Entity
@Table(name = "kitchen_article_choices")
public class KitchenArticleChoice {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "seller_nip", nullable = false, updatable = false, length = 10)
    private String sellerNip;

    @Column(nullable = false, updatable = false, length = 14)
    private String ean;

    @Column(nullable = false, updatable = false)
    private boolean kitchen;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "replaced_by")
    private UUID replacedBy;

    @Column(name = "replaced_at")
    private Instant replacedAt;

    protected KitchenArticleChoice() {
    }

    public KitchenArticleChoice(UUID storeId, String sellerNip, String ean, boolean kitchen, UUID by) {
        this.storeId = storeId;
        this.sellerNip = sellerNip;
        this.ean = ean;
        this.kitchen = kitchen;
        this.createdBy = by;
        this.createdAt = Instant.now();
    }

    public void replace(UUID by) {
        this.replacedBy = by;
        this.replacedAt = Instant.now();
    }

    public String getEan() {
        return ean;
    }

    public boolean isKitchen() {
        return kitchen;
    }
}
