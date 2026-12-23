package com.intermanage.backend.produceorder.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Artykuł z PDF-a formularza IMC. {@code code} to przyszły kod centrali, którego kartoteka jeszcze nie zna, więc
 * artykuł łączymy po nazwie: z rodzajem kalendarza i z nazwami naszych artykułów ({@code nameKeys}).
 */
@Entity
@Table(name = "produce_leaflet_lines")
public class ProduceLeafletLine {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "form_id", nullable = false, updatable = false)
    private ProduceLeafletForm form;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(length = 20, updatable = false)
    private String code;

    @Column(nullable = false, length = 200, updatable = false)
    private String name;

    @Column(length = 60, updatable = false)
    private String pack;

    @Column(name = "base_price", precision = 10, scale = 2, updatable = false)
    private BigDecimal basePrice;

    /** Cena bazowa po korekcie zapowiedzianej w formularzu; puste = bez korekty. */
    @Column(name = "corrected_base_price", precision = 10, scale = 2)
    private BigDecimal correctedBasePrice;

    @Column(name = "sale_price", precision = 10, scale = 2, updatable = false)
    private BigDecimal salePrice;

    @Column(name = "card_price", precision = 10, scale = 2, updatable = false)
    private BigDecimal cardPrice;

    @Column(name = "shelf_code", length = 20, updatable = false)
    private String shelfCode;

    /** Uwaga formularza do artykułu. */
    @Column(length = 300)
    private String note;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "kind_id")
    private ProduceKind kind;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "name_keys", nullable = false, columnDefinition = "varchar(255)[]")
    private List<String> nameKeys;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "edited_by")
    private AppUser editedBy;

    @Column(name = "edited_at")
    private Instant editedAt;

    protected ProduceLeafletLine() {
    }

    public ProduceLeafletLine(ProduceLeafletForm form, int lineNo, String code, String name, String pack,
            BigDecimal basePrice, BigDecimal correctedBasePrice, BigDecimal salePrice, BigDecimal cardPrice,
            String shelfCode, String note, ProduceKind kind, List<String> nameKeys) {
        this.form = form;
        this.lineNo = lineNo;
        this.code = code;
        this.name = name;
        this.pack = pack;
        this.basePrice = basePrice;
        this.correctedBasePrice = correctedBasePrice;
        this.salePrice = salePrice;
        this.cardPrice = cardPrice;
        this.shelfCode = shelfCode;
        this.note = note;
        this.kind = kind;
        this.nameKeys = List.copyOf(nameKeys);
    }

    /** Korekta i uwaga z ponownego odczytu; reszta pozycji, też ręcznie zmieniony rodzaj, zostaje. */
    public void correct(BigDecimal correctedBasePrice, String note) {
        this.correctedBasePrice = correctedBasePrice;
        this.note = note;
    }

    /** Ręczna zmiana rodzaju; artykuły dobrane w poprzednim rodzaju już nie pasują. */
    public void changeKind(ProduceKind kind, AppUser user) {
        this.kind = kind;
        this.nameKeys = List.of();
        this.editedBy = user;
        this.editedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public ProduceLeafletForm getForm() {
        return form;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public String getPack() {
        return pack;
    }

    public BigDecimal getBasePrice() {
        return basePrice;
    }

    public BigDecimal getCorrectedBasePrice() {
        return correctedBasePrice;
    }

    public BigDecimal getSalePrice() {
        return salePrice;
    }

    public BigDecimal getCardPrice() {
        return cardPrice;
    }

    public String getShelfCode() {
        return shelfCode;
    }

    public String getNote() {
        return note;
    }

    public ProduceKind getKind() {
        return kind;
    }

    public List<String> getNameKeys() {
        return nameKeys;
    }

    public Instant getEditedAt() {
        return editedAt;
    }
}
