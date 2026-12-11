package com.intermanage.backend.loyalty.entity;

import java.math.BigDecimal;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.loyalty.dto.ParsedLoyaltyReport;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Wiersz raportu wierności: rejon albo suma departamentu (opis w V259__portal_reports.sql). */
@Entity
@Table(name = "loyalty_report_lines")
public class LoyaltyReportLine {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "report_id", nullable = false, updatable = false)
    private LoyaltyReport report;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private ParsedLoyaltyReport.Kind kind;

    @Column(updatable = false)
    private String code;

    @Column(nullable = false, updatable = false)
    private String name;

    @Column(updatable = false)
    private String department;

    @Column(name = "base_purchase", precision = 16, scale = 2, updatable = false)
    private BigDecimal basePurchase;

    @Column(name = "ddd_purchase", precision = 16, scale = 2, updatable = false)
    private BigDecimal dddPurchase;

    @Column(name = "fifo_sales", precision = 16, scale = 2, updatable = false)
    private BigDecimal fifoSales;

    @Column(name = "fill_sales", precision = 16, scale = 2, updatable = false)
    private BigDecimal fillSales;

    @Column(name = "loyalty_index", precision = 12, scale = 6, updatable = false)
    private BigDecimal loyaltyIndex;

    @Column(precision = 8, scale = 4, updatable = false)
    private BigDecimal multiplier;

    @Column(name = "promo_share", precision = 8, scale = 4, updatable = false)
    private BigDecimal promoShare;

    protected LoyaltyReportLine() {
    }

    LoyaltyReportLine(LoyaltyReport report, int lineNo, ParsedLoyaltyReport.Line line) {
        this.report = report;
        this.lineNo = lineNo;
        this.kind = line.kind();
        this.code = line.code();
        this.name = line.name().length() > 200 ? line.name().substring(0, 200) : line.name();
        this.department = line.department() == null || line.department().length() <= 200 ? line.department()
                : line.department().substring(0, 200);
        this.basePurchase = line.basePurchase();
        this.dddPurchase = line.dddPurchase();
        this.fifoSales = line.fifoSales();
        this.fillSales = line.fillSales();
        this.loyaltyIndex = LoyaltyReport.scaled(line.loyaltyIndex(), 6);
        this.multiplier = LoyaltyReport.scaled(line.multiplier(), 4);
        this.promoShare = LoyaltyReport.scaled(line.promoShare(), 4);
    }

    public ParsedLoyaltyReport.Kind getKind() {
        return kind;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public String getDepartment() {
        return department;
    }

    public BigDecimal getLoyaltyIndex() {
        return loyaltyIndex;
    }

    public BigDecimal getMultiplier() {
        return multiplier;
    }
}
