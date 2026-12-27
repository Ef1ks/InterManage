package com.intermanage.backend.product.entity;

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
 * Zatwierdzone dopięcie kodu EAN do artykułu w Mercalys (V278, makro V282). Wpis mówi, że to zlecono: kod dopina makro
 * {@code CODE_LINK} ({@code jobId}), a czy kod jest już przy artykule, widać w kartotece i multikodach albo po oznaczeniu
 * jako zrobione. {@code failure}: powód, dla którego makro kodu nie dopięło. {@code noArticleAt}: karta artykułu
 * w Mercalys była pusta, artykuł zakłada plik CADBEZP ({@code fileItemId}). Anulowanie to znacznik. V286: opakowanie
 * ({@code salePack}) i współczynnik ceny kodu promocyjnego ({@code priceFactor}). V325: usunięcie kodu z artykułu
 * ({@code removal}).
 */
@Entity
@Table(name = "product_code_links")
public class ProductCodeLink {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(nullable = false, length = 13, updatable = false)
    private String itm8;

    @Column(nullable = false, length = 13, updatable = false)
    private String ean;

    @Column(updatable = false)
    private String name;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "done_by")
    private AppUser doneBy;

    @Column(name = "done_at")
    private Instant doneAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cancelled_by")
    private AppUser cancelledBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "no_deposit", nullable = false, updatable = false)
    private boolean noDeposit;

    @Column(name = "job_id")
    private UUID jobId;

    private String failure;

    @Column(name = "no_article_at")
    private Instant noArticleAt;

    @Column(name = "file_item_id")
    private UUID fileItemId;

    @Column(name = "purchase_price", precision = 12, scale = 2)
    private BigDecimal purchasePrice;

    @Column(name = "sale_price", precision = 12, scale = 2)
    private BigDecimal salePrice;

    @Column(name = "sale_pack", precision = 12, scale = 3, updatable = false)
    private BigDecimal salePack;

    @Column(name = "price_factor", precision = 10, scale = 3, updatable = false)
    private BigDecimal priceFactor;

    /** Artykuł, z którego makro najpierw usuwa ten kod (V300). */
    @Column(name = "moved_from_itm8", length = 13, updatable = false)
    private String movedFromItm8;

    /** EAN artykułu spoza raportu kartoteki (świeżo założony); {@link #itm8} ma wtedy ten sam EAN (V300). */
    @Column(name = "article_ean", length = 13, updatable = false)
    private String articleEan;

    /** Zlecenie w drugą stronę: kod ma zniknąć z artykułu {@link #itm8} (V325). */
    @Column(nullable = false, updatable = false)
    private boolean removal;

    protected ProductCodeLink() {
    }

    /** Usunięcie kodu z artykułu; {@code articleEan} jak przy dopięciu do świeżo założonego. */
    public static ProductCodeLink removal(UUID storeId, String itm8, String ean, String name, String articleEan,
            AppUser by) {
        ProductCodeLink link = new ProductCodeLink(storeId, itm8, ean, name, false, null, null, null, articleEan, by);
        link.removal = true;
        return link;
    }

    public ProductCodeLink(UUID storeId, String itm8, String ean, String name, boolean noDeposit, AppUser by) {
        this(storeId, itm8, ean, name, noDeposit, null, null, by);
    }

    /**
     * {@code salePack}: opakowanie kodu („Opak. sprzedaż”), {@code priceFactor}: współczynnik ceny kodu promocyjnego;
     * puste = makro zostawia wartość, którą wstawia Mercalys.
     */
    public ProductCodeLink(UUID storeId, String itm8, String ean, String name, boolean noDeposit, BigDecimal salePack,
            BigDecimal priceFactor, AppUser by) {
        this.storeId = storeId;
        this.itm8 = itm8;
        this.ean = ean;
        this.name = name;
        this.noDeposit = noDeposit;
        this.salePack = salePack;
        this.priceFactor = priceFactor;
        this.createdBy = by;
        this.createdAt = Instant.now();
    }

    /** Dopięcie z przeniesieniem z innego artykułu albo do świeżo założonego; puste = nie dotyczy. */
    public ProductCodeLink(UUID storeId, String itm8, String ean, String name, boolean noDeposit, BigDecimal salePack,
            BigDecimal priceFactor, String movedFromItm8, String articleEan, AppUser by) {
        this(storeId, itm8, ean, name, noDeposit, salePack, priceFactor, by);
        this.movedFromItm8 = movedFromItm8;
        this.articleEan = articleEan;
    }

    /** Kod poszedł do makra: wcześniejszy powód porażki już nie obowiązuje. */
    public void queued(UUID job) {
        jobId = job;
        failure = null;
    }

    /** Makro nie ruszyło albo nie dopięło kodu. */
    public void failed(String reason) {
        jobId = null;
        failure = reason;
    }

    /** Makro dopięło kod; potwierdzi to później raport multikodów. */
    public void linked() {
        jobId = null;
        failure = null;
        noArticleAt = null;
        done(null);
    }

    /** Karta artykułu w Mercalys była pusta: kod czeka na założenie artykułu. */
    public void noArticle() {
        jobId = null;
        failure = null;
        noArticleAt = Instant.now();
    }

    /** Makro skończyło się, a o tym kodzie nic nie powiedziało (przerwane przed nim): kod czeka dalej. */
    public void released(String reason) {
        jobId = null;
        failure = reason;
    }

    /** Plik CADBEZP z artykułem i cenami od pracownika poszedł do kolejki plików. */
    public void articleQueued(UUID fileItem, BigDecimal purchase, BigDecimal sale) {
        fileItemId = fileItem;
        purchasePrice = purchase;
        salePrice = sale;
        failure = null;
    }

    /** Artykuł z pliku jest w Mercalys: kod czeka na makro dopięcia. */
    public void articleLoaded() {
        noArticleAt = null;
        failure = null;
    }

    /** {@code by} puste: dopięcie potwierdził raport z kodem, a nie osoba. */
    public void done(AppUser by) {
        if (doneAt == null) {
            doneAt = Instant.now();
            doneBy = by;
        }
    }

    public void undone() {
        doneAt = null;
        doneBy = null;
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

    public UUID getId() {
        return id;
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

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getDoneAt() {
        return doneAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public boolean isNoDeposit() {
        return noDeposit;
    }

    public UUID getJobId() {
        return jobId;
    }

    public String getFailure() {
        return failure;
    }

    public Instant getNoArticleAt() {
        return noArticleAt;
    }

    public UUID getFileItemId() {
        return fileItemId;
    }

    public BigDecimal getPurchasePrice() {
        return purchasePrice;
    }

    public BigDecimal getSalePrice() {
        return salePrice;
    }

    public BigDecimal getSalePack() {
        return salePack;
    }

    public BigDecimal getPriceFactor() {
        return priceFactor;
    }

    public boolean isRemoval() {
        return removal;
    }

    public String getMovedFromItm8() {
        return movedFromItm8;
    }

    public String getArticleEan() {
        return articleEan;
    }
}
