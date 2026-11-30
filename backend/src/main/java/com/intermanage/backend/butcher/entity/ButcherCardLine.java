package com.intermanage.backend.butcher.entity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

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

/** Wyrób na karcie: kopia receptury z chwili zapisu, wyprodukowana ilość, partia wyrobu, termin i rozchód. */
@Entity
@Table(name = "butcher_card_lines")
public class ButcherCardLine {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "card_id", nullable = false)
    private ButcherCard card;

    @Column(nullable = false)
    private int position;

    @Column(name = "recipe_id", nullable = false)
    private UUID recipeId;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(name = "source_number")
    private Integer sourceNumber;

    @Column(name = "product_quantity", nullable = false, precision = 12, scale = 3)
    private BigDecimal productQuantity;

    @Column(name = "batch_yield", precision = 12, scale = 3)
    private BigDecimal batchYield;

    @Column(name = "chamber_temperature", precision = 6, scale = 1)
    private BigDecimal chamberTemperature;

    @Column(name = "core_temperature", precision = 6, scale = 1)
    private BigDecimal coreTemperature;

    @Column(name = "trial_days")
    private Integer trialDays;

    @Column(name = "production_batch", nullable = false, length = 40)
    private String productionBatch;

    @Column(name = "expiry_date")
    private LocalDate expiryDate;

    @OneToMany(mappedBy = "line", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("position")
    private List<ButcherCardItem> items = new ArrayList<>();

    protected ButcherCardLine() {
    }

    public ButcherCardLine(UUID recipeId, String name, Integer sourceNumber, BigDecimal productQuantity,
            BigDecimal batchYield, BigDecimal chamberTemperature, BigDecimal coreTemperature, Integer trialDays,
            String productionBatch, LocalDate expiryDate, List<ButcherCardItem> newItems) {
        this.recipeId = recipeId;
        this.name = name;
        this.sourceNumber = sourceNumber;
        this.productQuantity = productQuantity;
        this.batchYield = batchYield;
        this.chamberTemperature = chamberTemperature;
        this.coreTemperature = coreTemperature;
        this.trialDays = trialDays;
        this.productionBatch = productionBatch;
        this.expiryDate = expiryDate;
        for (ButcherCardItem item : newItems) {
            item.attachTo(this, items.size() + 1);
            items.add(item);
        }
    }

    void attachTo(ButcherCard card, int position) {
        this.card = card;
        this.position = position;
    }

    public int missingBatches() {
        return (int) items.stream().filter(item -> item.getBatchNumber() == null).count();
    }

    /** Mięso pobrane do produkcji (kg i l razem, gramy przeliczone). */
    public BigDecimal meatQuantity() {
        return items.stream().filter(ButcherCardItem::isMeat).map(ButcherCardItem::kilograms)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public UUID getId() {
        return id;
    }

    public int getPosition() {
        return position;
    }

    public UUID getRecipeId() {
        return recipeId;
    }

    public String getName() {
        return name;
    }

    public Integer getSourceNumber() {
        return sourceNumber;
    }

    public BigDecimal getProductQuantity() {
        return productQuantity;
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

    public Integer getTrialDays() {
        return trialDays;
    }

    public String getProductionBatch() {
        return productionBatch;
    }

    public LocalDate getExpiryDate() {
        return expiryDate;
    }

    public List<ButcherCardItem> getItems() {
        return items;
    }
}
