package com.intermanage.backend.delirecipe.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.Generated;
import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

/**
 * Gotowy wyrób garmażu z parametrami partii; skład to {@link DeliRecipeItem}. Z artykułem kartoteki łączy go nazwa
 * ({@link DeliRecipeLink}). Usunięcie to znacznik.
 */
@Entity
@Table(name = "deli_recipes")
public class DeliRecipe {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(name = "name_key", nullable = false, length = 200)
    private String nameKey;

    @Column(name = "batch_yield", precision = 12, scale = 3)
    private BigDecimal batchYield;

    @Column(name = "chamber_temperature", precision = 6, scale = 1)
    private BigDecimal chamberTemperature;

    @Column(name = "core_temperature", precision = 6, scale = 1)
    private BigDecimal coreTemperature;

    @Column(name = "mercalys_factor", precision = 12, scale = 4)
    private BigDecimal mercalysFactor;

    @Column(name = "trial_days")
    private Integer trialDays;

    @Column(name = "source_number")
    private Integer sourceNumber;

    @Column(name = "import_id", updatable = false)
    private UUID importId;

    /** Stały numer wyrobu do kodu na formularzu karty HACCP (W + numer), nadaje go baza. */
    @Generated
    @Column(name = "card_code", insertable = false, updatable = false)
    private Integer cardCode;

    /** Wyrób stoi na formularzu karty HACCP do wydruku. */
    @Column(name = "on_form", nullable = false)
    private boolean onForm = true;

    /** Cena jak w kalkulatorze cen: VAT, marża docelowa (pusta = standardowa), własna cena 1 kg i koszt pracy. */
    @Column(name = "vat_rate", nullable = false)
    private short vatRate = 5;

    @Column(name = "target_markup_percent", precision = 5, scale = 2)
    private BigDecimal targetMarkup;

    @Column(name = "manual_price", precision = 10, scale = 2)
    private BigDecimal manualPrice;

    /** Czas pracy na partię w minutach i stawka zł/h; bez któregoś nie ma kosztu pracy. */
    @Column(name = "labor_minutes")
    private Integer laborMinutes;

    @Column(name = "labor_rate", precision = 10, scale = 2)
    private BigDecimal laborRate;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by")
    private AppUser updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "deleted_by")
    private AppUser deletedBy;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected DeliRecipe() {
    }

    public DeliRecipe(UUID storeId, UUID importId, Integer sourceNumber, AppUser by) {
        this.storeId = storeId;
        this.importId = importId;
        this.sourceNumber = sourceNumber;
        this.createdBy = by;
        this.updatedBy = by;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public void update(String name, String nameKey, BigDecimal batchYield, BigDecimal chamberTemperature,
            BigDecimal coreTemperature, BigDecimal mercalysFactor, Integer trialDays, AppUser by) {
        this.name = name;
        this.nameKey = nameKey;
        this.batchYield = batchYield;
        this.chamberTemperature = chamberTemperature;
        this.coreTemperature = coreTemperature;
        this.mercalysFactor = mercalysFactor;
        this.trialDays = trialDays;
        this.updatedBy = by;
    }

    public void price(short vatRate, BigDecimal targetMarkup, BigDecimal manualPrice, Integer laborMinutes,
            BigDecimal laborRate) {
        this.vatRate = vatRate;
        this.targetMarkup = targetMarkup;
        this.manualPrice = manualPrice;
        boolean labor = laborMinutes != null && laborMinutes > 0 && laborRate != null && laborRate.signum() > 0;
        this.laborMinutes = labor ? laborMinutes : null;
        this.laborRate = labor ? laborRate : null;
    }

    /** Decyzja "Odśwież ceny" w Kalkulatorze cen (zostaw starą cenę albo weź wyliczoną). */
    public void setManualPrice(BigDecimal manualPrice) {
        this.manualPrice = manualPrice;
    }

    public short getVatRate() {
        return vatRate;
    }

    public BigDecimal getTargetMarkup() {
        return targetMarkup;
    }

    public BigDecimal getManualPrice() {
        return manualPrice;
    }

    public Integer getLaborMinutes() {
        return laborMinutes;
    }

    public BigDecimal getLaborRate() {
        return laborRate;
    }

    public void showOnForm(boolean onForm) {
        this.onForm = onForm;
    }

    public void touch(AppUser by) {
        this.updatedBy = by;
        this.updatedAt = Instant.now();
    }

    public void delete(AppUser by) {
        deletedAt = Instant.now();
        deletedBy = by;
    }

    public void restore() {
        deletedAt = null;
        deletedBy = null;
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public String getName() {
        return name;
    }

    public String getNameKey() {
        return nameKey;
    }

    public BigDecimal getBatchYield() {
        return batchYield;
    }

    public BigDecimal getChamberTemperature() {
        return chamberTemperature;
    }

    public BigDecimal getCoreTemperature() {
        return coreTemperature;
    }

    public BigDecimal getMercalysFactor() {
        return mercalysFactor;
    }

    public Integer getTrialDays() {
        return trialDays;
    }

    public Integer getSourceNumber() {
        return sourceNumber;
    }

    public Integer getCardCode() {
        return cardCode;
    }

    public boolean isOnForm() {
        return onForm;
    }

    public UUID getImportId() {
        return importId;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
