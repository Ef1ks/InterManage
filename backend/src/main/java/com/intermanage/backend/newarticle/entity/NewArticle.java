package com.intermanage.backend.newarticle.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.dataentry.component.Measure;
import com.intermanage.backend.newarticle.dto.NewArticleRequest;
import com.intermanage.backend.supplier.entity.Supplier;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Zlecone założenie kartoteki jednego towaru razem z kaucją albo kodem PLU (V279). Anulowanie to znacznik. */
@Entity
@Table(name = "new_articles")
public class NewArticle {

    private static final int ERROR_LENGTH = 500;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "proposal_id", updatable = false)
    private UUID proposalId;

    /** Kalkulacja nowego wyrobu, z której powstaje kartoteka. */
    @Column(name = "calculation_id", updatable = false)
    private UUID calculationId;

    /** Kiedy kalkulacja dostała założony artykuł (po raporcie kartoteki); od tej chwili zlecenie jej nie dotyczy. */
    @Column(name = "calculation_linked_at")
    private Instant calculationLinkedAt;

    @Column(nullable = false, length = 13, updatable = false)
    private String ean;

    @Column(nullable = false, length = 30, updatable = false)
    private String name;

    @Column(length = 100, updatable = false)
    private String brand;

    @Column(nullable = false, length = 4, updatable = false)
    private String unit;

    @Column(name = "net_content", nullable = false, precision = 12, scale = 3, updatable = false)
    private BigDecimal netContent;

    @Column(name = "subfamily_code", nullable = false, length = 6, updatable = false)
    private String subfamilyCode;

    @Column(name = "vat_percent", nullable = false, precision = 5, scale = 2, updatable = false)
    private BigDecimal vatPercent;

    @Column(name = "purchase_price", nullable = false, precision = 12, scale = 4, updatable = false)
    private BigDecimal purchasePrice;

    @Column(name = "sale_price", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal salePrice;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "supplier_id", nullable = false, updatable = false)
    private Supplier supplier;

    @Column(name = "deposit_code", updatable = false)
    private Short depositCode;

    @Column(nullable = false, updatable = false)
    private boolean weighed;

    /** Kod 24 i kod PLU jak przy wadze, ale artykuł i PLU na sztuki (wyrób z kalkulacji na sztuki). */
    @Column(name = "by_piece", nullable = false, updatable = false)
    private boolean byPiece;

    @Column(name = "plu_section", length = 1, updatable = false)
    private String pluSection;

    @Column(name = "label_format", length = 2, updatable = false)
    private String labelFormat;

    @Column(name = "shelf_life_days", updatable = false)
    private Integer shelfLifeDays;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private NewArticleStage stage;

    /** Plik nowych artykułów w kolejce plików sklepu. */
    @Column(name = "file_item_id")
    private UUID fileItemId;

    /** Makro kaucji albo kodu PLU. */
    @Column(name = "card_job_id")
    private UUID cardJobId;

    /** Makro oczekujących etykiet i cen na kasy. */
    @Column(name = "prices_job_id")
    private UUID pricesJobId;

    /** Na czym stanął bieżący etap. */
    @Column(length = ERROR_LENGTH)
    private String error;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "done_at")
    private Instant doneAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cancelled_by")
    private AppUser cancelledBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    protected NewArticle() {
    }

    /**
     * {@code ean} i {@code name} już sprawdzone; towar na wagę zawsze jest na kilogramy, chyba że {@code byPiece}:
     * wyrób z kodem PLU na sztuki.
     */
    public NewArticle(UUID storeId, String ean, String name, NewArticleRequest request, boolean byPiece,
            Supplier supplier, AppUser by) {
        this.storeId = storeId;
        this.proposalId = request.proposalId();
        this.calculationId = request.calculationId();
        this.ean = ean;
        this.name = name;
        this.brand = request.brand() == null || request.brand().isBlank() ? null : request.brand().strip();
        this.unit = byPiece ? Measure.PIECE : request.weighed() ? Measure.KG : request.unit();
        this.netContent = request.weighed() ? BigDecimal.ONE : request.netContent();
        this.subfamilyCode = request.subfamilyCode();
        this.vatPercent = request.vatPercent();
        this.purchasePrice = request.purchasePrice();
        this.salePrice = request.salePrice();
        this.supplier = supplier;
        this.depositCode = request.depositCode();
        this.weighed = request.weighed();
        this.byPiece = byPiece;
        this.pluSection = request.weighed() ? request.pluSection() : null;
        this.labelFormat = request.weighed() ? request.labelFormat() : null;
        this.shelfLifeDays = request.weighed() ? request.shelfLifeDays() : null;
        this.stage = NewArticleStage.ARTICLE;
        this.createdBy = by;
        this.createdAt = Instant.now();
    }

    public void fileQueued(UUID itemId) {
        fileItemId = itemId;
    }

    public void calculationLinked() {
        calculationLinkedAt = Instant.now();
    }

    /** Artykuł jest w programie sklepu: zostaje karta (kaucja, PLU) albo od razu ceny na kasy. */
    public void articleLoaded() {
        stage = needsCard() ? NewArticleStage.CARD : NewArticleStage.PRICES;
        error = null;
    }

    public void cardQueued(UUID jobId) {
        cardJobId = jobId;
        error = null;
    }

    /** Kaucja albo PLU ustawione: zostają ceny na kasy. */
    public void cardReady() {
        stage = NewArticleStage.PRICES;
        error = null;
    }

    public void pricesQueued(UUID jobId) {
        pricesJobId = jobId;
        error = null;
    }

    public void done() {
        stage = NewArticleStage.DONE;
        error = null;
        doneAt = Instant.now();
    }

    public void failed(String message) {
        error = message.length() > ERROR_LENGTH ? message.substring(0, ERROR_LENGTH) : message;
    }

    /** „Ponów”: ceny na kasy pójdą nowym makrem. */
    public void retried() {
        error = null;
        pricesJobId = null;
    }

    public void cancel(AppUser by) {
        if (cancelledAt == null) {
            cancelledAt = Instant.now();
            cancelledBy = by;
        }
    }

    public void restore() {
        cancelledAt = null;
        cancelledBy = null;
    }

    /** Czy po wczytaniu artykułu trzeba jeszcze ustawić coś na karcie. */
    public boolean needsCard() {
        return weighed || depositCode != null;
    }

    public boolean isActive() {
        return cancelledAt == null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getProposalId() {
        return proposalId;
    }

    public UUID getCalculationId() {
        return calculationId;
    }

    public String getEan() {
        return ean;
    }

    public String getName() {
        return name;
    }

    public String getBrand() {
        return brand;
    }

    public String getUnit() {
        return unit;
    }

    public BigDecimal getNetContent() {
        return netContent;
    }

    public String getSubfamilyCode() {
        return subfamilyCode;
    }

    public BigDecimal getVatPercent() {
        return vatPercent;
    }

    public BigDecimal getPurchasePrice() {
        return purchasePrice;
    }

    public BigDecimal getSalePrice() {
        return salePrice;
    }

    public Supplier getSupplier() {
        return supplier;
    }

    public Short getDepositCode() {
        return depositCode;
    }

    public boolean isWeighed() {
        return weighed;
    }

    public boolean isByPiece() {
        return byPiece;
    }

    public String getPluSection() {
        return pluSection;
    }

    public String getLabelFormat() {
        return labelFormat;
    }

    public Integer getShelfLifeDays() {
        return shelfLifeDays;
    }

    public NewArticleStage getStage() {
        return stage;
    }

    public UUID getFileItemId() {
        return fileItemId;
    }

    public UUID getCardJobId() {
        return cardJobId;
    }

    public UUID getPricesJobId() {
        return pricesJobId;
    }

    public String getError() {
        return error;
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getDoneAt() {
        return doneAt;
    }
}
