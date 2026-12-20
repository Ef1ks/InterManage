package com.intermanage.backend.product.entity;

import java.math.BigDecimal;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Para ITM8 + EAN z multikodów, tylko do odczytu: zapisuje je {@code ProductCodeImportRepository.merge} jednym
 * zapytaniem. Encja służy wyszukiwaniu artykułów po każdym obowiązującym EAN-ie ({@code current}), nie tylko głównym.
 */
@Entity
@Immutable
@Table(name = "product_codes")
public class ProductCode {

    @Id
    private UUID id;

    @Column(name = "store_id", nullable = false)
    private UUID storeId;

    @Column(name = "itm8", nullable = false, length = 13)
    private String itm8;

    @Column(name = "ean", nullable = false, length = 14)
    private String ean;

    @Column(name = "current", nullable = false)
    private boolean current;

    @Column(name = "prio", nullable = false)
    private boolean prio;

    @Column(length = 100)
    private String name;

    /** „Jedn.Sprzedaży”: Szt, kg, l… */
    @Column(name = "sale_unit")
    private String saleUnit;

    /** „Opak.sprzedaż”: ile opakowań artykułu sprzedaje kod (puszka z czteropaka 0,25). */
    @Column(name = "sale_pack", precision = 12, scale = 3)
    private BigDecimal salePack;

    /** „Współcz. ceny”: mnożnik ceny kodu (kod promocyjny 30… = 0,7). */
    @Column(name = "price_factor", precision = 10, scale = 3)
    private BigDecimal priceFactor;

    protected ProductCode() {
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

    public boolean isCurrent() {
        return current;
    }

    public boolean isPrio() {
        return prio;
    }

    public String getName() {
        return name;
    }

    public String getSaleUnit() {
        return saleUnit;
    }

    public BigDecimal getSalePack() {
        return salePack;
    }

    public BigDecimal getPriceFactor() {
        return priceFactor;
    }
}
