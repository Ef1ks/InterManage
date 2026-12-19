package com.intermanage.backend.salefix.entity;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.salefix.dto.SaleFixDraft;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Artykuł do naprawy: co ma być na karcie, z chwili zatwierdzenia (opis w V296). */
@Entity
@Table(name = "sale_fix_lines")
public class SaleFixLine {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "sale_fix_id", nullable = false, updatable = false)
    private UUID saleFixId;

    @Column(nullable = false, updatable = false)
    private int position;

    @Column(name = "proposal_id", updatable = false)
    private UUID proposalId;

    @Column(nullable = false, length = 13, updatable = false)
    private String itm8;

    @Column(nullable = false, length = 14, updatable = false)
    private String ean;

    @Column(updatable = false)
    private String name;

    @Column(nullable = false, updatable = false)
    private boolean weighed;

    @Column(name = "sale_type", updatable = false)
    private Short saleType;

    @Column(name = "unit_code", updatable = false)
    private Short unitCode;

    @Column(name = "net_content", precision = 12, scale = 3, updatable = false)
    private BigDecimal netContent;

    @Column(name = "till_code", nullable = false, updatable = false)
    private short tillCode;

    @Column(name = "till_allowed", nullable = false, length = 10, updatable = false)
    private String tillAllowed;

    @Column(name = "vat_code", updatable = false)
    private Short vatCode;

    @Column(nullable = false, updatable = false)
    private boolean unblock;

    protected SaleFixLine() {
    }

    public SaleFixLine(UUID saleFixId, int position, UUID proposalId, SaleFixDraft draft, Integer unitCode) {
        this.saleFixId = saleFixId;
        this.position = position;
        this.proposalId = proposalId;
        this.itm8 = draft.itm8();
        this.ean = draft.ean();
        this.name = draft.name();
        this.weighed = draft.weighed();
        this.saleType = draft.saleType() == null ? null : draft.saleType().shortValue();
        this.unitCode = unitCode == null ? null : unitCode.shortValue();
        this.netContent = draft.netContent();
        this.tillCode = (short) draft.tillCode();
        this.tillAllowed = draft.tillAllowed().stream().map(String::valueOf).collect(Collectors.joining(","));
        this.vatCode = draft.vatCode() == null ? null : draft.vatCode().shortValue();
        this.unblock = draft.unblock();
    }

    public UUID getSaleFixId() {
        return saleFixId;
    }

    public UUID getProposalId() {
        return proposalId;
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

    public Integer getSaleType() {
        return saleType == null ? null : saleType.intValue();
    }

    public Integer getUnitCode() {
        return unitCode == null ? null : unitCode.intValue();
    }

    public BigDecimal getNetContent() {
        return netContent;
    }

    public int getTillCode() {
        return tillCode;
    }

    public List<Integer> getTillAllowed() {
        return Arrays.stream(tillAllowed.split(",")).map(Integer::valueOf).toList();
    }

    public Integer getVatCode() {
        return vatCode == null ? null : vatCode.intValue();
    }

    public boolean isUnblock() {
        return unblock;
    }
}
