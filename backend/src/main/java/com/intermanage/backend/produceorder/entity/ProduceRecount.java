package com.intermanage.backend.produceorder.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.produceorder.component.StockCheck;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Przeliczony stan artykułu warzyw: ilość poszła plikiem inwentaryzacji do programu sklepu. */
@Entity
@Table(name = "produce_recounts")
public class ProduceRecount {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(nullable = false, length = 20, updatable = false)
    private String itm8;

    @Column(nullable = false, length = 20, updatable = false)
    private String ean;

    @Column(nullable = false, length = 200, updatable = false)
    private String name;

    @Column(nullable = false, updatable = false)
    private boolean weighed;

    @Enumerated(EnumType.STRING)
    @Column(length = 30, updatable = false)
    private StockCheck.Reason reason;

    @Column(name = "stock_before", nullable = false, precision = 12, scale = 3, updatable = false)
    private BigDecimal stockBefore;

    @Column(nullable = false, precision = 12, scale = 3, updatable = false)
    private BigDecimal quantity;

    @Column(name = "unit_cost", precision = 12, scale = 4, updatable = false)
    private BigDecimal unitCost;

    @Column(name = "collector_file_id", updatable = false)
    private UUID collectorFileId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "counted_by", updatable = false)
    private AppUser countedBy;

    @Column(name = "counted_at", nullable = false, updatable = false)
    private Instant countedAt;

    protected ProduceRecount() {
    }

    public ProduceRecount(UUID storeId, String itm8, String ean, String name, boolean weighed,
            StockCheck.Reason reason, BigDecimal stockBefore, BigDecimal quantity, BigDecimal unitCost,
            UUID collectorFileId, AppUser countedBy) {
        this.storeId = storeId;
        this.itm8 = itm8;
        this.ean = ean;
        this.name = name;
        this.weighed = weighed;
        this.reason = reason;
        this.stockBefore = stockBefore;
        this.quantity = quantity;
        this.unitCost = unitCost;
        this.collectorFileId = collectorFileId;
        this.countedBy = countedBy;
        this.countedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getItm8() {
        return itm8;
    }

    public String getEan() {
        return ean;
    }

    public String getName() {
        return name;
    }

    public boolean isWeighed() {
        return weighed;
    }

    public StockCheck.Reason getReason() {
        return reason;
    }

    public BigDecimal getStockBefore() {
        return stockBefore;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getUnitCost() {
        return unitCost;
    }

    public UUID getCollectorFileId() {
        return collectorFileId;
    }

    public AppUser getCountedBy() {
        return countedBy;
    }

    public Instant getCountedAt() {
        return countedAt;
    }
}
