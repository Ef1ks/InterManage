package com.intermanage.backend.intake.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.intake.component.DeliveryLiveListener;
import com.intermanage.backend.supplier.entity.Supplier;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * Dostawa zgłoszona telefonem przez magazyniera: dostawca, dokument, rozbieżności ilości i temperatura. Id nadaje
 * telefon, więc ponowiona wysyłka z kolejki nie tworzy drugiej dostawy. Anulowanie to znacznik.
 */
@Entity
@Table(name = "deliveries")
@EntityListeners(DeliveryLiveListener.class)
public class Delivery {

    @Id
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DeliveryKind kind;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DeliveryCategory category = DeliveryCategory.STANDARD;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "supplier_id")
    private Supplier supplier;

    @Column(name = "supplier_name", length = 200)
    private String supplierName;

    @Column(name = "supplier_nip", length = 10)
    private String supplierNip;

    @Column(name = "supplier_recognized", nullable = false)
    private boolean supplierRecognized;

    @Column(name = "document_number", length = 100)
    private String documentNumber;

    @Column(name = "document_date")
    private LocalDate documentDate;

    @Column(length = 2000)
    private String description;

    @Column(name = "quantities_match", nullable = false)
    private boolean quantitiesMatch = true;

    @Column(name = "discrepancy_note", length = 2000)
    private String discrepancyNote;

    @Enumerated(EnumType.STRING)
    @Column(name = "discrepancy_resolution", length = 20)
    private DiscrepancyResolution discrepancyResolution;

    @Column(name = "chilled_temperature", precision = 4, scale = 1)
    private BigDecimal chilledTemperature;

    @Column(name = "frozen_temperature", precision = 4, scale = 1)
    private BigDecimal frozenTemperature;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DeliveryStatus status = DeliveryStatus.NEW;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "confirmed_by")
    private AppUser confirmedBy;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cancelled_by")
    private AppUser cancelledBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false, updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "ksef_invoice_id")
    private UUID ksefInvoiceId;

    @Column(name = "invoice_linked_by")
    private UUID invoiceLinkedBy;

    @Column(name = "invoice_linked_at")
    private Instant invoiceLinkedAt;

    @Column(name = "correction_invoice_id")
    private UUID correctionInvoiceId;

    @Column(name = "invoice_ai_key", length = 64)
    private String invoiceAiKey;

    @Column(name = "invoice_ai_reason", length = 500)
    private String invoiceAiReason;

    @Column(name = "invoice_picked_by_ai", nullable = false)
    private boolean invoicePickedByAi;

    /** Refaktura bazy innej dostawy, na której są też pozycje tej WZ (rozpoznane przez AI). */
    @Column(name = "shared_invoice_id")
    private UUID sharedInvoiceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_state", length = 20)
    private EntryState entryState;

    @Column(name = "entry_error", length = 1000)
    private String entryError;

    @Column(name = "entry_proposal")
    private String entryProposal;

    @Column(name = "entry_started_by")
    private UUID entryStartedBy;

    @Column(name = "entry_started_at")
    private Instant entryStartedAt;

    @Column(name = "entered_at")
    private Instant enteredAt;

    @Column(name = "entry_edits")
    private Integer entryEdits;

    @Column(name = "entry_auto", nullable = false)
    private boolean entryAuto;

    @Column(name = "xml_queue_item_id")
    private UUID xmlQueueItemId;

    @Column(name = "xml_saved_at")
    private Instant xmlSavedAt;

    @Column(name = "product_file_item_id")
    private UUID productFileItemId;

    @Column(name = "price_file_id")
    private UUID priceFileId;

    @Column(name = "close_job_id")
    private UUID closeJobId;

    @Column(name = "deposit_job_id")
    private UUID depositJobId;

    /** Dostawa czeka w kolejce zamknięć; makro zamyka kolejkę sklepu co godzinę ({@code closeQueued}). */
    @Column(name = "close_queued_at")
    private Instant closeQueuedAt;

    @Column(name = "sla_notified_at")
    private Instant slaNotifiedAt;

    protected Delivery() {
    }

    public Delivery(UUID id, UUID storeId, DeliveryKind kind, AppUser createdBy) {
        this.id = id;
        this.storeId = storeId;
        this.kind = kind;
        this.createdBy = createdBy;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    /** Dostawca z listy ({@code supplier}) albo wpisany ręcznie (nazwa i NIP). */
    public void supplier(Supplier supplier, String name, String nip, boolean recognized) {
        this.supplier = supplier;
        this.supplierName = name;
        this.supplierNip = nip;
        this.supplierRecognized = recognized;
    }

    public void document(String number, LocalDate date) {
        this.documentNumber = number;
        this.documentDate = date;
    }

    public void describe(String description) {
        this.description = description;
    }

    public void quantities(boolean match, String note, DiscrepancyResolution resolution) {
        this.quantitiesMatch = match;
        this.discrepancyNote = match ? null : note;
        this.discrepancyResolution = match ? null : resolution;
    }

    public void temperatures(BigDecimal chilled, BigDecimal frozen) {
        this.chilledTemperature = chilled;
        this.frozenTemperature = frozen;
    }

    public void categorize(DeliveryCategory category) {
        this.category = category;
    }

    /** Tylko zwykła dostawa dostaje fakturę i wprowadzanie; kosztowa, gratis i z bazy czekają we własnych zakładkach. */
    public boolean isForEntry() {
        return category == DeliveryCategory.STANDARD;
    }

    public void confirm(AppUser by, Instant at) {
        this.status = DeliveryStatus.CONFIRMED;
        this.confirmedBy = by;
        this.confirmedAt = at;
    }

    public void cancel(AppUser by, Instant at) {
        this.cancelledBy = by;
        this.cancelledAt = at;
    }

    public void restore() {
        this.cancelledBy = null;
        this.cancelledAt = null;
    }

    public boolean isCancelled() {
        return cancelledAt != null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public DeliveryKind getKind() {
        return kind;
    }

    public DeliveryCategory getCategory() {
        return category;
    }

    public Supplier getSupplier() {
        return supplier;
    }

    public String getSupplierName() {
        return supplierName;
    }

    public String getSupplierNip() {
        return supplierNip;
    }

    public boolean isSupplierRecognized() {
        return supplierRecognized;
    }

    public String getDocumentNumber() {
        return documentNumber;
    }

    public LocalDate getDocumentDate() {
        return documentDate;
    }

    public String getDescription() {
        return description;
    }

    public boolean isQuantitiesMatch() {
        return quantitiesMatch;
    }

    public String getDiscrepancyNote() {
        return discrepancyNote;
    }

    public DiscrepancyResolution getDiscrepancyResolution() {
        return discrepancyResolution;
    }

    public BigDecimal getChilledTemperature() {
        return chilledTemperature;
    }

    public BigDecimal getFrozenTemperature() {
        return frozenTemperature;
    }

    public DeliveryStatus getStatus() {
        return status;
    }

    public AppUser getConfirmedBy() {
        return confirmedBy;
    }

    public Instant getConfirmedAt() {
        return confirmedAt;
    }

    public AppUser getCancelledBy() {
        return cancelledBy;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    /** Faktura KSeF dostawy; {@code by} pusty = dopasowana sama. {@code null} odpina fakturę. */
    public void invoice(UUID invoiceId, UUID by) {
        this.ksefInvoiceId = invoiceId;
        this.invoiceLinkedBy = invoiceId == null ? null : by;
        this.invoiceLinkedAt = invoiceId == null ? null : Instant.now();
        this.correctionInvoiceId = null;
        this.invoicePickedByAi = false;
        this.sharedInvoiceId = null;
    }

    /** Pozycje tej WZ są na fakturze innej dostawy: wchodzą razem z tamtą. */
    public void sharedInvoice(UUID invoiceId) {
        this.sharedInvoiceId = invoiceId;
    }

    public UUID getSharedInvoiceId() {
        return sharedInvoiceId;
    }

    /** Faktura wybrana przez AI ze zdjęcia WZ (dopasowana sama, z uzasadnieniem modelu). */
    public void invoiceByAi(UUID invoiceId, String reason) {
        invoice(invoiceId, null);
        this.invoicePickedByAi = true;
        this.invoiceAiReason = cut(reason);
    }

    /** O te faktury i zdjęcie model już pytano ({@code reason}: jego odpowiedź, gdy żadnej nie wybrał). */
    public void invoiceAiChecked(String key, String reason) {
        this.invoiceAiKey = key;
        if (!invoicePickedByAi) {
            this.invoiceAiReason = cut(reason);
        }
    }

    /** Model nie odpowiedział: powód do karty, bez klucza, więc automat zapyta znowu. */
    public void invoiceAiFailed(String reason) {
        if (!invoicePickedByAi && ksefInvoiceId == null) {
            this.invoiceAiReason = cut(reason);
        }
    }

    private static String cut(String value) {
        return value == null || value.isBlank() ? null : value.strip().length() > 500
                ? value.strip().substring(0, 500) : value.strip();
    }

    public String getInvoiceAiKey() {
        return invoiceAiKey;
    }

    public String getInvoiceAiReason() {
        return invoiceAiReason;
    }

    public boolean isInvoicePickedByAi() {
        return invoicePickedByAi;
    }

    public void correction(UUID invoiceId) {
        this.correctionInvoiceId = invoiceId;
    }

    /**
     * Nowy podgląd zmian (JSON) albo stan bez podglądu ({@code MANUAL}, błąd). Ślady poprzedniego podejścia (plik XML
     * zapisany przez agenta, pliki, makra) znikają: z nimi ponowne „Wprowadź” po błędzie czekało w zapisie bez końca, bo
     * zapis nowego pliku XML brał tylko dostawę bez zapisanego.
     */
    public void proposal(EntryState state, String proposal, String error, UUID by) {
        this.entryState = state;
        this.entryProposal = proposal;
        this.entryError = error;
        this.entryStartedBy = by;
        this.entryStartedAt = Instant.now();
        this.xmlQueueItemId = null;
        this.xmlSavedAt = null;
        this.productFileItemId = null;
        this.priceFileId = null;
        this.closeJobId = null;
        this.depositJobId = null;
        this.closeQueuedAt = null;
    }

    /** Zmiana podglądu w trakcie przeglądania (np. artykuł wybrany ręcznie); kto i kiedy zaczął, zostaje. */
    public void updateProposal(EntryState state, String proposal, String error) {
        this.entryState = state;
        this.entryProposal = proposal;
        this.entryError = error;
    }

    /**
     * Podgląd zaakceptowany: plik XML w kolejce agenta albo, przy nowych artykułach, najpierw ich plik
     * ({@code productFileItemId}), a plik XML dopiero po nich ({@link #xmlQueued}).
     */
    public void saving(String proposal, int edits, boolean auto, UUID xmlQueueItemId, UUID priceFileId,
            UUID productFileItemId) {
        this.entryState = EntryState.SAVING;
        this.entryProposal = proposal;
        this.entryEdits = edits;
        this.entryAuto = auto;
        this.xmlQueueItemId = xmlQueueItemId;
        this.priceFileId = priceFileId;
        this.productFileItemId = productFileItemId;
        this.entryError = null;
    }

    /** Nowe artykuły są w programie sklepu: plik XML faktury (z nowym id eksportu w podglądzie) w kolejce agenta. */
    public void xmlQueued(String proposal, UUID xmlQueueItemId) {
        this.entryState = EntryState.SAVING;
        this.entryProposal = proposal;
        this.xmlQueueItemId = xmlQueueItemId;
        this.entryError = null;
    }

    /** Czeka na potwierdzenie nowych artykułów: ich plik jest, pliku XML faktury jeszcze nie ma. */
    public boolean isWaitingForArticles() {
        return (entryState == EntryState.SAVING || entryState == EntryState.FAILED) && productFileItemId != null
                && xmlQueueItemId == null;
    }

    /** Agent zapisał plik XML. */
    public void xmlSaved() {
        this.xmlSavedAt = Instant.now();
    }

    /** Zmiana cen po zapisie pliku XML (plik CTRLPRIX); zamknięcie dopiero, gdy program sklepu ją wczyta. */
    public void pricesQueued(UUID priceFileId) {
        this.priceFileId = priceFileId;
    }

    /** „Wygeneruj XML ponownie” po błędzie: nowy plik XML w kolejce agenta, dalej jak po pierwszym zapisie. */
    public void xmlRegenerated(String proposal, UUID xmlQueueItemId) {
        this.entryState = EntryState.SAVING;
        this.entryProposal = proposal;
        this.xmlQueueItemId = xmlQueueItemId;
        this.xmlSavedAt = null;
        this.closeJobId = null;
        this.closeQueuedAt = null;
        this.entryError = null;
    }

    /** Makro kaucji ruszyło; zamknięcie po jego końcu. */
    public void depositing(UUID jobId) {
        this.depositJobId = jobId;
    }

    /** Artykuły i kaucje są już w programie sklepu: zamknie ją najbliższe godzinne makro zamknięć. */
    public void queueClose() {
        this.closeQueuedAt = Instant.now();
        this.entryError = null;
    }

    public void closing(UUID jobId) {
        this.entryState = EntryState.CLOSING;
        this.closeJobId = jobId;
        this.closeQueuedAt = null;
    }

    public void entered() {
        this.entryState = EntryState.ENTERED;
        this.enteredAt = Instant.now();
        this.entryError = null;
    }

    public void failed(String error) {
        this.entryState = EntryState.FAILED;
        this.closeQueuedAt = null;
        this.entryError = error == null ? null : error.substring(0, Math.min(error.length(), 1000));
    }

    /** Cofnięcie wprowadzania (podgląd odrzucony, ponowne podejście). */
    public void resetEntry() {
        this.entryState = null;
        this.entryProposal = null;
        this.entryError = null;
        this.xmlQueueItemId = null;
        this.xmlSavedAt = null;
        this.productFileItemId = null;
        this.priceFileId = null;
        this.closeJobId = null;
        this.depositJobId = null;
        this.closeQueuedAt = null;
    }

    public void slaNotified() {
        this.slaNotifiedAt = Instant.now();
    }

    public UUID getKsefInvoiceId() {
        return ksefInvoiceId;
    }

    public UUID getInvoiceLinkedBy() {
        return invoiceLinkedBy;
    }

    public Instant getInvoiceLinkedAt() {
        return invoiceLinkedAt;
    }

    public UUID getCorrectionInvoiceId() {
        return correctionInvoiceId;
    }

    public EntryState getEntryState() {
        return entryState;
    }

    public String getEntryError() {
        return entryError;
    }

    public String getEntryProposal() {
        return entryProposal;
    }

    public UUID getEntryStartedBy() {
        return entryStartedBy;
    }

    public Instant getEntryStartedAt() {
        return entryStartedAt;
    }

    public Instant getEnteredAt() {
        return enteredAt;
    }

    public Integer getEntryEdits() {
        return entryEdits;
    }

    public boolean isEntryAuto() {
        return entryAuto;
    }

    public UUID getXmlQueueItemId() {
        return xmlQueueItemId;
    }

    public Instant getXmlSavedAt() {
        return xmlSavedAt;
    }

    public UUID getDepositJobId() {
        return depositJobId;
    }

    public UUID getProductFileItemId() {
        return productFileItemId;
    }

    public UUID getPriceFileId() {
        return priceFileId;
    }

    public Instant getCloseQueuedAt() {
        return closeQueuedAt;
    }

    public UUID getCloseJobId() {
        return closeJobId;
    }

    public Instant getSlaNotifiedAt() {
        return slaNotifiedAt;
    }
}
