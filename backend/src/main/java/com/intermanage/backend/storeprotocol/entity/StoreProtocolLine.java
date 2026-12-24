package com.intermanage.backend.storeprotocol.entity;

import java.math.BigDecimal;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Artykuł protokołu z ilością, którą zatwierdziła osoba (opis w V323). */
@Entity
@Table(name = "store_protocol_lines")
public class StoreProtocolLine {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "protocol_id", nullable = false, updatable = false)
    private UUID protocolId;

    @Column(nullable = false, updatable = false)
    private int position;

    @Column(nullable = false, length = 13, updatable = false)
    private String itm8;

    @Column(nullable = false, length = 14, updatable = false)
    private String ean;

    @Column(updatable = false)
    private String name;

    @Column(nullable = false, precision = 12, scale = 3, updatable = false)
    private BigDecimal quantity;

    protected StoreProtocolLine() {
    }

    public StoreProtocolLine(UUID protocolId, int position, String itm8, String ean, String name,
            BigDecimal quantity) {
        this.protocolId = protocolId;
        this.position = position;
        this.itm8 = itm8;
        this.ean = ean;
        this.name = name;
        this.quantity = quantity;
    }

    public UUID getProtocolId() {
        return protocolId;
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
