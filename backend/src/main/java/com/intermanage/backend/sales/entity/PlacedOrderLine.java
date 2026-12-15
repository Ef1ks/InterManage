package com.intermanage.backend.sales.entity;

import java.math.BigDecimal;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Artykuł z raportu złożonych zamówień, z ilością zsumowaną z całego okresu raportu. */
@Entity
@Table(name = "placed_order_lines")
public class PlacedOrderLine {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "import_id", nullable = false, updatable = false)
    private PlacedOrderImport orderImport;

    @Column(nullable = false, length = 13, updatable = false)
    private String itm8;

    @Column(length = 14, updatable = false)
    private String ean;

    @Column(nullable = false, precision = 14, scale = 3, updatable = false)
    private BigDecimal quantity;

    protected PlacedOrderLine() {
    }

    public PlacedOrderLine(PlacedOrderImport orderImport, String itm8, String ean, BigDecimal quantity) {
        this.orderImport = orderImport;
        this.itm8 = itm8;
        this.ean = ean;
        this.quantity = quantity;
    }

    public String getItm8() {
        return itm8;
    }

    public String getEan() {
        return ean;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }
}
