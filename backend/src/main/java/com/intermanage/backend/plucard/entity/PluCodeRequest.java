package com.intermanage.backend.plucard.entity;

import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/** Kod PLU dla artykułu na prośbę z asystenta (opis w V287__plu_code_requests.sql). */
@Entity
@Table(name = "plu_code_requests")
public class PluCodeRequest {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "proposal_id", updatable = false)
    private UUID proposalId;

    /** Zlecenia z jednego „Tak”: jedno makro PLU, gdy rozliczą się wszystkie ich kody 24. */
    @Column(name = "batch_id", nullable = false, updatable = false)
    private UUID batchId;

    @Column(nullable = false, length = 13, updatable = false)
    private String itm8;

    @Column(updatable = false)
    private String name;

    @Column(name = "scale_ean", nullable = false, length = 13, updatable = false)
    private String scaleEan;

    @Column(name = "code_link_id", updatable = false)
    private UUID codeLinkId;

    @Column(updatable = false)
    private String composition;

    @Column(updatable = false)
    private String producer;

    @Column(updatable = false)
    private String storage;

    @Column(name = "shelf_life_days", updatable = false)
    private Integer shelfLifeDays;

    /** Kod PLU, który już jest na kodzie 24, makro usuwa i zakłada od nowa. */
    @Column(name = "replace_plu", nullable = false, updatable = false)
    private boolean replacePlu;

    /** Zmiana samych tekstów i terminu Karty PLU, która już jest: bez jednostki, typu i nowego kodu. */
    @Column(name = "texts_only", nullable = false, updatable = false)
    private boolean textsOnly;

    /** Samo usunięcie kodu PLU, bez nowego (V325). */
    @Column(name = "remove_plu", nullable = false, updatable = false)
    private boolean removePlu;

    /** Pola Karty PLU do wyczyszczenia, po przecinku; puste = żadne (V325). */
    @Column(name = "clear_fields", length = 100, updatable = false)
    private String clearFields;

    @Column(name = "macro_job_id")
    private UUID macroJobId;

    private String failure;

    /** Numer PLU odczytany przez makro; pusty przy gotowym zleceniu = nie udało się go odczytać. */
    @Column(name = "plu_code", length = 4)
    private String pluCode;

    @Column(name = "done_at")
    private Instant doneAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", nullable = false, updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cancelled_by")
    private AppUser cancelledBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    protected PluCodeRequest() {
    }

    public PluCodeRequest(UUID storeId, UUID batchId, UUID proposalId, String itm8, String name, String scaleEan,
            UUID codeLinkId, String composition, String producer, String storage, Integer shelfLifeDays,
            boolean replacePlu, boolean textsOnly, boolean removePlu, Set<PluCardField> clear, AppUser createdBy) {
        this.removePlu = removePlu;
        this.clearFields = clear.isEmpty() ? null
                : clear.stream().sorted().map(PluCardField::name).collect(Collectors.joining(","));
        this.storeId = storeId;
        this.batchId = batchId;
        this.proposalId = proposalId;
        this.itm8 = itm8;
        this.name = name;
        this.scaleEan = scaleEan;
        this.codeLinkId = codeLinkId;
        this.composition = composition;
        this.producer = producer;
        this.storage = storage;
        this.shelfLifeDays = shelfLifeDays;
        this.replacePlu = replacePlu;
        this.textsOnly = textsOnly;
        this.createdBy = createdBy;
    }

    @PrePersist
    void prePersist() {
        createdAt = Instant.now();
    }

    /** Makro Karty PLU zlecone. */
    public void sent(UUID job) {
        macroJobId = job;
        failure = null;
    }

    /** Dopięcie kodu 24 albo makro nie wyszło; {@code macroJobId} zostaje (wynik makra przy zleceniu). */
    public void failed(String reason) {
        failure = reason;
    }

    /** Makro skończyło ten artykuł, także gdy potem stanęło na innym. */
    public void done(String plu) {
        pluCode = plu == null || plu.isEmpty() ? null : plu;
        doneAt = Instant.now();
        failure = null;
    }

    /** Makro wycofane z kolejki, zanim ruszyło: zlecenie czeka na nowe. */
    public void unsent() {
        macroJobId = null;
    }

    /** „Ponów”: zlecenie czeka znowu na dopięcie kodu albo na nowe makro. */
    public void retried() {
        failure = null;
        macroJobId = null;
    }

    public void cancel(AppUser by) {
        cancelledBy = by;
        cancelledAt = Instant.now();
    }

    public void restore() {
        cancelledBy = null;
        cancelledAt = null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getProposalId() {
        return proposalId;
    }

    public UUID getBatchId() {
        return batchId;
    }

    public String getItm8() {
        return itm8;
    }

    public String getName() {
        return name;
    }

    public String getScaleEan() {
        return scaleEan;
    }

    public UUID getCodeLinkId() {
        return codeLinkId;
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

    public Integer getShelfLifeDays() {
        return shelfLifeDays;
    }

    public boolean isReplacePlu() {
        return replacePlu;
    }

    public boolean isTextsOnly() {
        return textsOnly;
    }

    public boolean isRemovePlu() {
        return removePlu;
    }

    public Set<PluCardField> getClearFields() {
        return clearFields == null ? Set.of()
                : Arrays.stream(clearFields.split(",")).map(PluCardField::valueOf).collect(Collectors.toSet());
    }

    public UUID getMacroJobId() {
        return macroJobId;
    }

    public String getFailure() {
        return failure;
    }

    public String getPluCode() {
        return pluCode;
    }

    public Instant getDoneAt() {
        return doneAt;
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }
}
