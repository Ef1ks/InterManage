package com.intermanage.backend.stocktransfer.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.stocktransfer.dto.StockTransferDraft;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

/**
 * Jedna operacja w Mercalys: z którego artykułu schodzi i na który wchodzi stan (opis w V301), przy gratisach także
 * {@code others} (V321). Ilości zawsze dodatnie.
 */
@Entity
@Table(name = "stock_transfer_lines")
public class StockTransferLine {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "transfer_id", nullable = false, updatable = false)
    private UUID transferId;

    @Column(nullable = false, updatable = false)
    private int position;

    @Column(name = "proposal_id", updatable = false)
    private UUID proposalId;

    @Column(name = "from_itm8", nullable = false, length = 13, updatable = false)
    private String fromItm8;

    @Column(name = "from_ean", nullable = false, length = 13, updatable = false)
    private String fromEan;

    @Column(name = "from_name", updatable = false)
    private String fromName;

    @Column(name = "from_quantity", nullable = false, precision = 12, scale = 3, updatable = false)
    private BigDecimal fromQuantity;

    @Column(name = "to_itm8", nullable = false, length = 13, updatable = false)
    private String toItm8;

    @Column(name = "to_ean", nullable = false, length = 13, updatable = false)
    private String toEan;

    @Column(name = "to_name", updatable = false)
    private String toName;

    @Column(name = "to_quantity", nullable = false, precision = 12, scale = 3, updatable = false)
    private BigDecimal toQuantity;

    @ElementCollection
    @CollectionTable(name = "stock_transfer_targets", joinColumns = @JoinColumn(name = "line_id"))
    @OrderColumn(name = "position")
    private List<StockTransferTarget> others = new ArrayList<>();

    @Column(name = "macro_position")
    private Integer macroPosition;

    @Column(name = "done_at")
    private Instant doneAt;

    protected StockTransferLine() {
    }

    public StockTransferLine(UUID transferId, int position, UUID proposalId, StockTransferDraft draft) {
        this.transferId = transferId;
        this.position = position;
        this.proposalId = proposalId;
        this.fromItm8 = draft.from().itm8();
        this.fromEan = draft.from().ean();
        this.fromName = draft.from().name();
        this.fromQuantity = draft.from().quantity();
        this.toItm8 = draft.to().itm8();
        this.toEan = draft.to().ean();
        this.toName = draft.to().name();
        this.toQuantity = draft.to().quantity();
        draft.others().forEach(side -> others.add(new StockTransferTarget(side)));
    }

    /** Miejsce w nowym makrze, od 1; {@code null} = nie ma jej w makrze. */
    public void inMacro(Integer place) {
        macroPosition = place;
    }

    /** Stan jest przeniesiony: ta para nie pójdzie już do żadnego makra. */
    public void done() {
        doneAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getTransferId() {
        return transferId;
    }

    public UUID getProposalId() {
        return proposalId;
    }

    public String getFromItm8() {
        return fromItm8;
    }

    public String getFromEan() {
        return fromEan;
    }

    public String getFromName() {
        return fromName;
    }

    public BigDecimal getFromQuantity() {
        return fromQuantity;
    }

    public String getToItm8() {
        return toItm8;
    }

    public String getToEan() {
        return toEan;
    }

    public String getToName() {
        return toName;
    }

    public BigDecimal getToQuantity() {
        return toQuantity;
    }

    public List<StockTransferTarget> getOthers() {
        return others;
    }

    public Integer getMacroPosition() {
        return macroPosition;
    }

    public Instant getDoneAt() {
        return doneAt;
    }
}
