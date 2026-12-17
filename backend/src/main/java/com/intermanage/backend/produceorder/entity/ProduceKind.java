package com.intermanage.backend.produceorder.entity;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.common.component.ReportText;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Rodzaj warzywa albo owocu w kalendarzu sezonowości, wspólny dla wszystkich sklepów: „Borówka” łączy opakowania 125 g i
 * 250 g, kraje i kalibry. Usunięcie to znacznik.
 */
@Entity
@Table(name = "produce_kinds")
public class ProduceKind {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(name = "name_key", nullable = false, length = 80)
    private String nameKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ProduceCategory category = ProduceCategory.OTHER;

    /** Podstawowy asortyment: w sezonie powinien być na stoisku. */
    @Column(nullable = false)
    private boolean core;

    /** Popyt w miesiącach od stycznia (0-100); {@code null} = jeszcze bez opisu. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "month_demand", columnDefinition = "integer[]")
    private List<Integer> monthDemand;

    /** 12 znaków od stycznia: P = polski, I = z importu, - = praktycznie brak. */
    @Column(name = "month_origins", length = 12)
    private String monthOrigins;

    @Column(name = "shelf_life_days")
    private Integer shelfLifeDays;

    @Column(length = 300)
    private String note;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "edited_by")
    private AppUser editedBy;

    @Column(name = "edited_at")
    private Instant editedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "deleted_by")
    private AppUser deletedBy;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected ProduceKind() {
    }

    public ProduceKind(String name) {
        rename(name);
        this.createdAt = Instant.now();
    }

    private void rename(String name) {
        this.name = name;
        this.nameKey = ReportText.normalize(name);
    }

    public void describe(ProduceCategory category, boolean core, List<Integer> monthDemand, String monthOrigins,
            Integer shelfLifeDays, String note) {
        this.category = category;
        this.core = core;
        this.monthDemand = List.copyOf(monthDemand);
        this.monthOrigins = monthOrigins;
        this.shelfLifeDays = shelfLifeDays;
        this.note = note;
    }

    public void edit(String name, ProduceCategory category, boolean core, List<Integer> monthDemand,
            String monthOrigins, Integer shelfLifeDays, String note, AppUser user) {
        rename(name);
        describe(category, core, monthDemand, monthOrigins, shelfLifeDays, note);
        this.editedBy = user;
        this.editedAt = Instant.now();
    }

    public void delete(AppUser user) {
        this.deletedBy = user;
        this.deletedAt = Instant.now();
    }

    public void restore() {
        this.deletedBy = null;
        this.deletedAt = null;
    }

    public boolean isDescribed() {
        return monthDemand != null;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getNameKey() {
        return nameKey;
    }

    public ProduceCategory getCategory() {
        return category;
    }

    public boolean isCore() {
        return core;
    }

    public List<Integer> getMonthDemand() {
        return monthDemand;
    }

    public String getMonthOrigins() {
        return monthOrigins;
    }

    public Integer getShelfLifeDays() {
        return shelfLifeDays;
    }

    public String getNote() {
        return note;
    }

    public Instant getEditedAt() {
        return editedAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }
}
