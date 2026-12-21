package com.intermanage.backend.produce.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Artykuł z kartoteki (albo nowy artykuł bez ITM8) w dostawie Kontroli cen zakupów świeżych: zakup, cena BL (dostawa z bazy) albo cena sugerowana z marży
 * (faktura) i cena sprzedaży z chwili wczytania. Po „Zmień ceny” ma nową cenę ({@code newPrice}) i znika z tabeli.
 */
@Entity
@Table(name = "produce_lines")
public class ProduceLine {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "batch_id", nullable = false, updatable = false)
    private ProduceBatch batch;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    /** Brak = nowy artykuł (szkic z faktury), ITM8 będzie w kartotece po jej imporcie. */
    @Column(length = 13, updatable = false)
    private String itm8;

    @Column(length = 14, updatable = false)
    private String ean;

    @Column(nullable = false, length = 200, updatable = false)
    private String name;

    @Column(length = 100, updatable = false)
    private String brand;

    /** Podrodzina z chwili wczytania (V307): warzywa albo mięso, gdy artykułu nie ma jeszcze w kartotece. */
    @Column(name = "subfamily_code", length = 6, updatable = false)
    private String subfamilyCode;

    @Column(precision = 12, scale = 3, updatable = false)
    private BigDecimal quantity;

    @Column(name = "purchase_net", precision = 12, scale = 4, updatable = false)
    private BigDecimal purchaseNet;

    @Column(name = "vat_percent", precision = 5, scale = 2, updatable = false)
    private BigDecimal vatPercent;

    @Column(name = "base_price", precision = 10, scale = 2, updatable = false)
    private BigDecimal basePrice;

    @Column(name = "suggested_price", precision = 10, scale = 2, updatable = false)
    private BigDecimal suggestedPrice;

    @Column(name = "sale_price", precision = 10, scale = 2, updatable = false)
    private BigDecimal salePrice;

    @Column(name = "new_price", precision = 10, scale = 2)
    private BigDecimal newPrice;

    @Column(nullable = false)
    private boolean promo;

    @Column(name = "changed_at")
    private Instant changedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "changed_by")
    private AppUser changedBy;

    @Column(name = "price_file_id")
    private UUID priceFileId;

    @Column(name = "macro_job_id")
    private UUID macroJobId;

    @Column(name = "superseded_at")
    private Instant supersededAt;

    protected ProduceLine() {
    }

    public ProduceLine(ProduceBatch batch, int lineNo, String itm8, String ean, String name, String brand,
            BigDecimal quantity, BigDecimal purchaseNet, BigDecimal vatPercent, BigDecimal basePrice,
            BigDecimal suggestedPrice, BigDecimal salePrice, String subfamilyCode) {
        this.batch = batch;
        this.subfamilyCode = subfamilyCode == null || subfamilyCode.isBlank() ? null
                : subfamilyCode.strip().length() > 6 ? subfamilyCode.strip().substring(0, 6) : subfamilyCode.strip();
        this.lineNo = lineNo;
        this.itm8 = itm8;
        this.ean = ean;
        this.name = name.length() > 200 ? name.substring(0, 200) : name;
        this.brand = brand == null || brand.length() <= 100 ? brand : brand.substring(0, 100);
        this.quantity = quantity;
        this.purchaseNet = purchaseNet;
        this.vatPercent = vatPercent;
        this.basePrice = basePrice;
        this.suggestedPrice = suggestedPrice;
        this.salePrice = salePrice;
    }

    /** Nowa cena poszła do programu sklepu: plikiem zmiany cen albo (artykuł w promocji) makrem ceny zwykłej. */
    public void changed(BigDecimal price, boolean promo, UUID priceFileId, UUID macroJobId, AppUser by, Instant at) {
        this.newPrice = price;
        this.promo = promo;
        this.priceFileId = priceFileId;
        this.macroJobId = macroJobId;
        this.changedBy = by;
        this.changedAt = at;
    }

    public boolean isChanged() {
        return changedAt != null;
    }

    /** Nowsza dostawa tego samego artykułu przyszła, zanim ktoś zmienił cenę: ta pozycja znika z tabeli. */
    public void supersede(Instant at) {
        this.supersededAt = at;
    }

    public boolean isSuperseded() {
        return supersededAt != null;
    }

    /** W tabeli do ustawienia ceny: bez zmienionej ceny i bez nowszej dostawy tego artykułu. */
    public boolean isOpen() {
        return changedAt == null && supersededAt == null;
    }

    public Instant getSupersededAt() {
        return supersededAt;
    }

    public UUID getId() {
        return id;
    }

    public ProduceBatch getBatch() {
        return batch;
    }

    public int getLineNo() {
        return lineNo;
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

    public String getSubfamilyCode() {
        return subfamilyCode;
    }

    public String getBrand() {
        return brand;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getPurchaseNet() {
        return purchaseNet;
    }

    public BigDecimal getVatPercent() {
        return vatPercent;
    }

    public BigDecimal getBasePrice() {
        return basePrice;
    }

    public BigDecimal getSuggestedPrice() {
        return suggestedPrice;
    }

    public BigDecimal getSalePrice() {
        return salePrice;
    }

    public BigDecimal getNewPrice() {
        return newPrice;
    }

    public boolean isPromo() {
        return promo;
    }

    public Instant getChangedAt() {
        return changedAt;
    }

    public AppUser getChangedBy() {
        return changedBy;
    }

    public UUID getPriceFileId() {
        return priceFileId;
    }

    public UUID getMacroJobId() {
        return macroJobId;
    }
}
