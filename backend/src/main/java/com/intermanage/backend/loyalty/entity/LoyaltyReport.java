package com.intermanage.backend.loyalty.entity;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.loyalty.dto.ParsedLoyaltyReport;
import com.intermanage.backend.store.entity.Store;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

/**
 * Raport wierności sklepu (opis w V259__portal_reports.sql). Ponowne wgranie tego samego okresu daje poprzedniemu
 * znacznik {@code replacedAt}.
 */
@Entity
@Table(name = "loyalty_reports")
public class LoyaltyReport {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id", nullable = false, updatable = false)
    private Store store;

    @Column(name = "period_from", nullable = false, updatable = false)
    private LocalDate periodFrom;

    @Column(name = "period_to", nullable = false, updatable = false)
    private LocalDate periodTo;

    @Column(name = "loyalty_format", updatable = false)
    private String loyaltyFormat;

    @Column(name = "fifo_until", updatable = false)
    private LocalDate fifoUntil;

    @Column(name = "fill_from", updatable = false)
    private LocalDate fillFrom;

    @Column(name = "fill_to", updatable = false)
    private LocalDate fillTo;

    @Column(name = "total_multiplier", precision = 8, scale = 4, updatable = false)
    private BigDecimal totalMultiplier;

    @Column(name = "file_name", nullable = false, updatable = false)
    private String fileName;

    @Column(name = "portal_file_id", updatable = false)
    private UUID portalFileId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "imported_by", updatable = false)
    private AppUser importedBy;

    @Column(name = "imported_at", nullable = false, updatable = false)
    private Instant importedAt;

    @Column(name = "replaced_at")
    private Instant replacedAt;

    @OneToMany(mappedBy = "report", cascade = CascadeType.PERSIST)
    @OrderBy("lineNo")
    private List<LoyaltyReportLine> lines = new ArrayList<>();

    protected LoyaltyReport() {
    }

    public LoyaltyReport(Store store, ParsedLoyaltyReport parsed, String fileName, UUID portalFileId,
            AppUser importedBy) {
        this.store = store;
        this.periodFrom = parsed.periodFrom();
        this.periodTo = parsed.periodTo();
        this.loyaltyFormat = parsed.loyaltyFormat();
        this.fifoUntil = parsed.fifoUntil();
        this.fillFrom = parsed.fillFrom();
        this.fillTo = parsed.fillTo();
        this.totalMultiplier = scaled(parsed.totalMultiplier(), 4);
        this.fileName = fileName;
        this.portalFileId = portalFileId;
        this.importedBy = importedBy;
        this.importedAt = Instant.now();
        int lineNo = 0;
        for (ParsedLoyaltyReport.Line line : parsed.lines()) {
            lines.add(new LoyaltyReportLine(this, ++lineNo, line));
        }
    }

    static BigDecimal scaled(BigDecimal value, int scale) {
        return value == null ? null : value.setScale(scale, RoundingMode.HALF_UP);
    }

    public void replace() {
        replacedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public LocalDate getPeriodFrom() {
        return periodFrom;
    }

    public LocalDate getPeriodTo() {
        return periodTo;
    }

    public List<LoyaltyReportLine> getLines() {
        return lines;
    }
}
