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

/** Pozycja oferty hurtowni. Id z sekwencji co 50, bo oferta ma setki pozycji zapisywanych naraz. */
@Entity
@Table(name = "supplier_offer_lines")
public class SupplierOfferLine {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "supplier_offer_lines_seq")
    @SequenceGenerator(name = "supplier_offer_lines_seq", sequenceName = "supplier_offer_lines_seq",
            allocationSize = 50)
    private Long id;

    @Column(name = "offer_id", nullable = false, updatable = false)
    private UUID offerId;

    @Column(nullable = false, updatable = false)
    private int position;

    @Column(nullable = false, length = 500, updatable = false)
    private String name;

    @Column(length = 20, updatable = false)
    private String ean;

    @Column(name = "supplier_code", length = 40, updatable = false)
    private String supplierCode;

    @Column(name = "vat_rate", precision = 5, scale = 2, updatable = false)
    private BigDecimal vatRate;

    @Column(length = 20, updatable = false)
    private String unit;

    @Column(name = "net_price", precision = 12, scale = 4, updatable = false)
    private BigDecimal netPrice;

    @Column(name = "pack_size", precision = 12, scale = 3, updatable = false)
    private BigDecimal packSize;

    @Column(name = "sale_price_gross", precision = 12, scale = 2, updatable = false)
    private BigDecimal salePriceGross;

    @Column(nullable = false, updatable = false)
    private boolean deposit;

    protected SupplierOfferLine() {
    }

    public SupplierOfferLine(UUID offerId, int position, String name, String ean, String supplierCode,
            BigDecimal vatRate, String unit, BigDecimal netPrice, BigDecimal packSize, BigDecimal salePriceGross,
            boolean deposit) {
        this.offerId = offerId;
        this.position = position;
        this.name = name;
        this.ean = ean;
        this.supplierCode = supplierCode;
        this.vatRate = vatRate;
        this.unit = unit;
        this.netPrice = netPrice;
        this.packSize = packSize;
        this.salePriceGross = salePriceGross;
        this.deposit = deposit;
    }

    public Long getId() {
        return id;
    }

    public UUID getOfferId() {
        return offerId;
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

    public BigDecimal getVatRate() {
        return vatRate;
    }

    public String getUnit() {
        return unit;
    }

    public BigDecimal getNetPrice() {
        return netPrice;
    }

    public BigDecimal getPackSize() {
        return packSize;
    }

    public BigDecimal getSalePriceGross() {
        return salePriceGross;
    }

    public boolean isDeposit() {
        return deposit;
    }
}
