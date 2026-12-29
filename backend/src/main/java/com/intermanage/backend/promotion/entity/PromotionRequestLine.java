package com.intermanage.backend.promotion.entity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.promotion.dto.PromotionDraft;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Artykuł promocji z asystenta: cena brutto, ostatni dzień i marża z chwili zatwierdzenia. */
@Entity
@Table(name = "promotion_request_lines")
public class PromotionRequestLine {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "request_id", nullable = false, updatable = false)
    private UUID requestId;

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

    /** Pusta, gdy zmienia się sama cena zakupu. */
    @Column(precision = 7, scale = 2, updatable = false)
    private BigDecimal price;

    /** Nowa cena zakupu netto na karcie artykułu; pusta = bez zmiany (V331). */
    @Column(name = "new_purchase_price", precision = 7, scale = 2, updatable = false)
    private BigDecimal newPurchasePrice;

    /** Pusty przy zmianie ceny (bez końca). */
    @Column(name = "date_to", updatable = false)
    private LocalDate dateTo;

    @Column(name = "last_purchase_price", precision = 12, scale = 4, updatable = false)
    private BigDecimal lastPurchasePrice;

    @Column(name = "margin_percent", precision = 9, scale = 2, updatable = false)
    private BigDecimal marginPercent;

    /** Osoba potwierdziła ostrzeżenie o marży albo cenie. */
    @Column(nullable = false, updatable = false)
    private boolean confirmed;

    protected PromotionRequestLine() {
    }

    public PromotionRequestLine(UUID requestId, int position, UUID proposalId, PromotionDraft draft) {
        this.requestId = requestId;
        this.position = position;
        this.proposalId = proposalId;
        this.itm8 = draft.itm8();
        this.ean = draft.ean();
        this.name = draft.name();
        this.price = draft.price();
        this.newPurchasePrice = draft.newPurchasePrice();
        this.dateTo = draft.dateTo();
        this.lastPurchasePrice = draft.lastPurchasePrice();
        this.marginPercent = draft.marginPercent();
        this.confirmed = draft.warning() != null;
    }

    public UUID getRequestId() {
        return requestId;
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

    public BigDecimal getPrice() {
        return price;
    }

    public BigDecimal getNewPurchasePrice() {
        return newPurchasePrice;
    }

    public LocalDate getDateTo() {
        return dateTo;
    }
}
