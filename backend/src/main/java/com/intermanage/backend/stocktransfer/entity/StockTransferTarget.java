package com.intermanage.backend.stocktransfer.entity;

import java.math.BigDecimal;

import com.intermanage.backend.stocktransfer.dto.StockTransferDraft;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/** Kolejny artykuł na plusie tej samej operacji (gratisy, opis w V321). Ilość dodatnia. */
@Embeddable
public class StockTransferTarget {

    @Column(nullable = false, length = 13)
    private String itm8;

    @Column(nullable = false, length = 13)
    private String ean;

    @Column
    private String name;

    @Column(nullable = false, precision = 12, scale = 3)
    private BigDecimal quantity;

    protected StockTransferTarget() {
    }

    StockTransferTarget(StockTransferDraft.Side side) {
        this.itm8 = side.itm8();
        this.ean = side.ean();
        this.name = side.name();
        this.quantity = side.quantity();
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

    public BigDecimal getQuantity() {
        return quantity;
    }
}
