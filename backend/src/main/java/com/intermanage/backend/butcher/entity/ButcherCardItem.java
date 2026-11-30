package com.intermanage.backend.butcher.entity;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.product.entity.Product;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Rozchód surowca albo przyprawy w wyrobie: ilość z receptury przeliczona na wyprodukowaną ilość, artykuł i numer
 * partii z najnowszego przyjęcia do dnia produkcji ({@code null} = brak partii).
 */
@Entity
@Table(name = "butcher_card_items")
public class ButcherCardItem {

    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "line_id", nullable = false)
    private ButcherCardLine line;

    @Column(nullable = false)
    private int position;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(nullable = false)
    private boolean meat;

    @Column(nullable = false, precision = 14, scale = 4)
    private BigDecimal quantity;

    @Column(nullable = false, length = 10)
    private String unit;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id")
    private Product product;

    @Column(name = "batch_number", length = 40)
    private String batchNumber;

    protected ButcherCardItem() {
    }

    public ButcherCardItem(String name, boolean meat, BigDecimal quantity, String unit, Product product,
            String batchNumber) {
        this.name = name;
        this.meat = meat;
        this.quantity = quantity;
        this.unit = unit;
        this.product = product;
        this.batchNumber = batchNumber;
    }

    void attachTo(ButcherCardLine line, int position) {
        this.line = line;
        this.position = position;
    }

    /** Ilość w kg (l jak kg, g i ml przez 1000, sztuki 0). */
    public BigDecimal kilograms() {
        return switch (unit) {
            case "kg", "l" -> quantity;
            case "g", "ml" -> quantity.divide(THOUSAND, 4, RoundingMode.HALF_UP);
            default -> BigDecimal.ZERO;
        };
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public boolean isMeat() {
        return meat;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public String getUnit() {
        return unit;
    }

    public Product getProduct() {
        return product;
    }

    public String getBatchNumber() {
        return batchNumber;
    }
}
