package com.intermanage.backend.transfernote.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Linia MM z aplikacji (opis kolumn w V316). Usunięcie to znacznik {@code removedAt}. */
@Entity
@Table(name = "transfer_note_lines")
public class TransferNoteLine {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "note_id", nullable = false, updatable = false)
    private UUID noteId;

    @Column(nullable = false, updatable = false)
    private int position;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private TransferLineSource source;

    @Column(name = "order_item_id")
    private UUID orderItemId;

    @Column(length = 13)
    private String itm8;

    @Column(length = 14)
    private String ean;

    @Column(length = 255)
    private String name;

    @Column(length = 100)
    private String brand;

    @Column(length = 20)
    private String unit;

    @Column(name = "ordered_quantity", precision = 10, scale = 3)
    private BigDecimal orderedQuantity;

    @Column(precision = 10, scale = 3)
    private BigDecimal quantity;

    @Column(name = "unit_net", precision = 14, scale = 4)
    private BigDecimal unitNet;

    @Column(name = "vat_percent", precision = 5, scale = 2)
    private BigDecimal vatPercent;

    /** Nazwa odczytana z formularza. */
    @Column(name = "read_name", length = 255, updatable = false)
    private String readName;

    /** Co sprawdzić na kartce. */
    @Column(name = "read_note", length = 500)
    private String readNote;

    /** Artykuły do wyboru (JSON), gdy odczytana nazwa nie wskazuje jednego. */
    @Column(columnDefinition = "text")
    private String candidates;

    /** Artykuł z MM sklepu wydającego, któremu odpowiada linia przyjęcia. */
    @Column(name = "source_itm8", length = 13)
    private String sourceItm8;

    @Column(name = "source_ean", length = 14)
    private String sourceEan;

    /** Ile policzył magazynier; {@code quantity} mogło zostać potem poprawione na komputerze. */
    @Column(name = "counted_quantity", precision = 10, scale = 3, updatable = false)
    private BigDecimal countedQuantity;

    @Column(name = "count_note", length = 300, updatable = false)
    private String countNote;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "changed_by")
    private AppUser changedBy;

    @Column(name = "changed_at")
    private Instant changedAt;

    @Column(name = "removed_at")
    private Instant removedAt;

    protected TransferNoteLine() {
    }

    public TransferNoteLine(UUID noteId, int position, TransferLineSource source, BigDecimal orderedQuantity,
            BigDecimal quantity, String readName, String readNote) {
        this.noteId = noteId;
        this.position = position;
        this.source = source;
        this.orderedQuantity = orderedQuantity;
        this.quantity = quantity;
        this.readName = cut(readName, 255);
        this.readNote = cut(readNote, 500);
    }

    /** Linia przygotowana przed zapisaniem MM. */
    public void note(UUID id) {
        noteId = id;
    }

    public void article(String newItm8, String newEan, String newName, String newBrand, String newUnit,
            BigDecimal newUnitNet, BigDecimal newVatPercent) {
        itm8 = newItm8;
        ean = newEan;
        name = cut(newName, 255);
        brand = cut(newBrand, 100);
        unit = cut(newUnit, 20);
        unitNet = newUnitNet;
        vatPercent = newVatPercent;
        candidates = null;
    }

    /** {@code issued}: ile zostało do przyjęcia z MM drugiego sklepu. */
    public void sourceArticle(String issuedItm8, String issuedEan, BigDecimal issued) {
        sourceItm8 = issuedItm8;
        sourceEan = issuedEan;
        orderedQuantity = issued;
    }

    /** Artykuł drugiego sklepu; ilość do porównania zostaje. */
    public void sourceArticle(String otherItm8, String otherEan) {
        sourceItm8 = otherItm8;
        sourceEan = otherEan;
    }

    /** Wynik liczenia magazyniera. */
    public void counted(BigDecimal value, String note) {
        countedQuantity = value;
        countNote = cut(note, 300);
    }

    public void changed(AppUser by) {
        changedBy = by;
        changedAt = Instant.now();
    }

    public void candidates(String json) {
        candidates = json;
    }

    public void orderItem(UUID item, BigDecimal ordered) {
        orderItemId = item;
        orderedQuantity = ordered;
    }

    /** Ilość od osoby: uwaga z odczytu przestaje być potrzebna. */
    public void quantity(BigDecimal value) {
        quantity = value;
        readNote = null;
    }

    public void removed(boolean value) {
        removedAt = value ? Instant.now() : null;
    }

    private static String cut(String text, int length) {
        return text == null || text.length() <= length ? text : text.substring(0, length);
    }

    /** Wchodzi do MM: nieusunięta, z ilością różną od zera. */
    public boolean counts() {
        return removedAt == null && quantity != null && quantity.signum() != 0;
    }

    public UUID getId() {
        return id;
    }

    public UUID getNoteId() {
        return noteId;
    }

    public int getPosition() {
        return position;
    }

    public TransferLineSource getSource() {
        return source;
    }

    public UUID getOrderItemId() {
        return orderItemId;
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

    public String getBrand() {
        return brand;
    }

    public BigDecimal getCountedQuantity() {
        return countedQuantity;
    }

    public String getCountNote() {
        return countNote;
    }

    public AppUser getChangedBy() {
        return changedBy;
    }

    public Instant getChangedAt() {
        return changedAt;
    }

    public String getUnit() {
        return unit;
    }

    public BigDecimal getOrderedQuantity() {
        return orderedQuantity;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getUnitNet() {
        return unitNet;
    }

    public BigDecimal getVatPercent() {
        return vatPercent;
    }

    public String getReadName() {
        return readName;
    }

    public String getReadNote() {
        return readNote;
    }

    public String getCandidates() {
        return candidates;
    }

    public String getSourceItm8() {
        return sourceItm8;
    }

    public String getSourceEan() {
        return sourceEan;
    }

    public Instant getRemovedAt() {
        return removedAt;
    }
}
