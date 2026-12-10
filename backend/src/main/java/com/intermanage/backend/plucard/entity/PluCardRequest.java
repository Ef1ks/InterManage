package com.intermanage.backend.plucard.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.product.entity.Product;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/** Karta PLU ze zdjęcia etykiety (opis w V232__plu_card_requests.sql). */
@Entity
@Table(name = "plu_card_requests")
public class PluCardRequest {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "photo_content_type", nullable = false, updatable = false)
    private String photoContentType;

    @Column(nullable = false, updatable = false)
    private byte[] photo;

    @Column(name = "label_name")
    private String labelName;

    private String composition;

    private String producer;

    private String storage;

    @Enumerated(EnumType.STRING)
    @Column(name = "product_type", nullable = false)
    private PluProductType productType;

    /** Termin wpisany ręcznie przy rodzaju „Inne”; wędliny i sery mają stały termin z rodzaju. */
    @Column(name = "shelf_life_days")
    private Integer otherShelfLifeDays;

    @Column(precision = 4, scale = 3)
    private BigDecimal confidence;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "candidate_ids", nullable = false, columnDefinition = "uuid[]")
    private List<UUID> candidateIds = new ArrayList<>();

    private String barcodes;

    @Column(name = "barcode_match", nullable = false)
    private boolean barcodeMatch;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id")
    private Product product;

    @Column(name = "macro_job_id")
    private UUID macroJobId;

    @Column(name = "labels_job_id")
    private UUID labelsJobId;

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cancelled_by")
    private AppUser cancelledBy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", nullable = false, updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PluCardRequest() {
    }

    public PluCardRequest(UUID storeId, String photoContentType, byte[] photo, AppUser createdBy) {
        this.storeId = storeId;
        this.photoContentType = photoContentType;
        this.photo = photo;
        this.createdBy = createdBy;
        this.productType = PluProductType.OTHER;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    /** Odczyt etykiety (albo poprawka z telefonu): teksty już oczyszczone i przycięte. */
    public void describe(String labelName, String composition, String producer, String storage,
            PluProductType productType) {
        this.labelName = labelName;
        this.composition = composition;
        this.producer = producer;
        this.storage = storage;
        this.productType = productType;
    }

    public void propose(List<UUID> candidateIds, BigDecimal confidence) {
        this.candidateIds = new ArrayList<>(candidateIds);
        this.confidence = confidence;
    }

    /** Kody z etykiety i czy artykuł znalazł się po nich (bez zgadywania przez AI). */
    public void readBarcodes(List<String> codes, boolean matched) {
        this.barcodes = codes.isEmpty() ? null : String.join(" ", codes);
        this.barcodeMatch = matched;
    }

    public void choose(Product product) {
        this.product = product;
    }

    public void sent(UUID macroJobId, Instant at) {
        this.macroJobId = macroJobId;
        this.sentAt = at;
        this.labelsJobId = null;
    }

    public void labelsStarted(UUID labelsJobId) {
        this.labelsJobId = labelsJobId;
    }

    public void cancel(AppUser by, Instant at) {
        this.cancelledBy = by;
        this.cancelledAt = at;
    }

    public void restore() {
        this.cancelledBy = null;
        this.cancelledAt = null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getPhotoContentType() {
        return photoContentType;
    }

    public byte[] getPhoto() {
        return photo;
    }

    public String getLabelName() {
        return labelName;
    }

    public String getComposition() {
        return composition;
    }

    public String getProducer() {
        return producer;
    }

    public String getStorage() {
        return storage;
    }

    public PluProductType getProductType() {
        return productType;
    }

    public Integer getShelfLifeDays() {
        return productType == PluProductType.OTHER ? otherShelfLifeDays : productType.shelfLifeDays();
    }

    /** Termin z telefonu przy rodzaju „Inne” (null = bez zmian w Mercalys); przy innym rodzaju się nie liczy. */
    public void setOtherShelfLifeDays(Integer days) {
        this.otherShelfLifeDays = productType == PluProductType.OTHER ? days : null;
    }

    public BigDecimal getConfidence() {
        return confidence;
    }

    public List<UUID> getCandidateIds() {
        return candidateIds;
    }

    public List<String> getBarcodes() {
        return barcodes == null ? List.of() : List.of(barcodes.split(" "));
    }

    public boolean isBarcodeMatch() {
        return barcodeMatch;
    }

    public Product getProduct() {
        return product;
    }

    public UUID getMacroJobId() {
        return macroJobId;
    }

    public UUID getLabelsJobId() {
        return labelsJobId;
    }

    public Instant getSentAt() {
        return sentAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
