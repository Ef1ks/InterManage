package com.intermanage.backend.bakery.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.product.entity.Product;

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

/** Pozycja odczytana ze skanu WZ z przypiętym artykułem (opis w V310__bakery_scan_lines.sql). */
@Entity
@Table(name = "bakery_wz_scan_lines")
public class BakeryWzScanLine {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "scan_id", nullable = false, updatable = false)
    private BakeryWzScan scan;

    @Column(nullable = false, updatable = false)
    private int position;

    @Column(nullable = false, updatable = false)
    private String name;

    @Column(precision = 12, scale = 3, updatable = false)
    private BigDecimal quantity;

    @Column(name = "return_quantity", precision = 12, scale = 3, updatable = false)
    private BigDecimal returnQuantity;

    @Column(updatable = false, columnDefinition = "text")
    private String note;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id")
    private Product product;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private BakeryScanMatch source;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "assigned_by")
    private AppUser assignedBy;

    @Column(name = "assigned_at")
    private Instant assignedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "replaced_at")
    private Instant replacedAt;

    protected BakeryWzScanLine() {
    }

    public BakeryWzScanLine(BakeryWzScan scan, int position, String name, BigDecimal quantity,
            BigDecimal returnQuantity, String note, Product product, BakeryScanMatch source) {
        this.scan = scan;
        this.position = position;
        this.name = name;
        this.quantity = quantity;
        this.returnQuantity = returnQuantity;
        this.note = note;
        this.product = product;
        this.source = source;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    /** Artykuł wybrany przez pracownika; {@code null} = pozycja bez artykułu. */
    public void assign(Product product, AppUser user) {
        this.product = product;
        this.source = BakeryScanMatch.MANUAL;
        this.assignedBy = user;
        this.assignedAt = Instant.now();
    }

    /** Ta sama nazwa przypięta przez pracownika na innej pozycji: artykuł z zapamiętanej nazwy. */
    public void remember(Product product) {
        this.product = product;
        this.source = BakeryScanMatch.REMEMBERED;
    }

    /** Ponowny odczyt skanu: poprzednie pozycje zostają w bazie. */
    public void replace() {
        replacedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public BakeryWzScan getScan() {
        return scan;
    }

    public int getPosition() {
        return position;
    }

    public String getName() {
        return name;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getReturnQuantity() {
        return returnQuantity;
    }

    public String getNote() {
        return note;
    }

    public Product getProduct() {
        return product;
    }

    public BakeryScanMatch getSource() {
        return source;
    }

    public boolean isReplaced() {
        return replacedAt != null;
    }
}
