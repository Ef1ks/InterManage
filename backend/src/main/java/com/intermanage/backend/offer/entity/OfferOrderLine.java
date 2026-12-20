package com.intermanage.backend.offer.entity;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;

/** Pozycja zamówienia u hurtowni, z danymi i ceną z chwili złożenia. */
@Entity
@Table(name = "offer_order_lines")
public class OfferOrderLine {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "offer_order_lines_seq")
    @SequenceGenerator(name = "offer_order_lines_seq", sequenceName = "offer_order_lines_seq", allocationSize = 50)
    private Long id;

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "product_id", nullable = false, updatable = false)
    private Long productId;

    @Column(name = "position", nullable = false, updatable = false)
    private int position;

    @Column(name = "name", nullable = false, length = 500, updatable = false)
    private String name;

    @Column(name = "ean", length = 20, updatable = false)
    private String ean;

    @Column(name = "supplier_code", length = 40, updatable = false)
    private String supplierCode;

    @Column(name = "unit", length = 20, updatable = false)
    private String unit;

    @Column(name = "pack_size", precision = 12, scale = 3, updatable = false)
    private BigDecimal packSize;

    @Column(name = "vat_rate", precision = 5, scale = 2, updatable = false)
    private BigDecimal vatRate;

    @Column(name = "net_price", precision = 12, scale = 4, updatable = false)
    private BigDecimal netPrice;

    @Column(name = "quantity", nullable = false, precision = 12, scale = 3, updatable = false)
    private BigDecimal quantity;

    protected OfferOrderLine() {
    }

    public OfferOrderLine(UUID orderId, int position, OfferProduct product, BigDecimal quantity) {
        this.orderId = orderId;
        this.productId = product.getId();
        this.position = position;
        this.name = product.getName();
        this.ean = product.getEan();
        this.supplierCode = product.getSupplierCode();
        this.unit = product.getUnit();
        this.packSize = product.getPackSize();
        this.vatRate = product.getVatRate();
        this.netPrice = product.getNetPrice();
        this.quantity = quantity;
    }

    public Long getId() {
        return id;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public Long getProductId() {
        return productId;
    }

    public int getPosition() {
        return position;
    }

    public String getName() {
        return name;
    }

    public String getEan() {
        return ean;
    }

    public String getSupplierCode() {
        return supplierCode;
    }

    public String getUnit() {
        return unit;
    }

    public BigDecimal getPackSize() {
        return packSize;
    }

    public BigDecimal getVatRate() {
        return vatRate;
    }

    public BigDecimal getNetPrice() {
        return netPrice;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }
}
