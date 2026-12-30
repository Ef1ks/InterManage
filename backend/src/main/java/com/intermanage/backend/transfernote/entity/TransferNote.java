package com.intermanage.backend.transfernote.entity;

import java.time.Instant;
import java.time.LocalDate;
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

/** MM przygotowana w aplikacji: szkic do zatwierdzenia, potem plik i makro (opis w V316). */
@Entity
@Table(name = "transfer_notes")
public class TransferNote {

    private static final int MESSAGE_LENGTH = 500;
    private static final int NAME_LENGTH = 255;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private TransferNoteKind kind;

    @Column(name = "target_store_id")
    private UUID targetStoreId;

    @Column(name = "target_name", length = NAME_LENGTH)
    private String targetName;

    @Column(name = "deli_order_id")
    private UUID deliOrderId;

    @Column(name = "delivery_date")
    private LocalDate deliveryDate;

    @Column(name = "source_note_id")
    private UUID sourceNoteId;

    @Column(name = "source_document_id")
    private UUID sourceDocumentId;

    @Column(name = "source_number", length = 60)
    private String sourceNumber;

    @Column(name = "file_name", length = 120)
    private String fileName;

    @Column
    private Integer copies;

    @Column(name = "macro_job_id")
    private UUID macroJobId;

    @Column(length = MESSAGE_LENGTH)
    private String failure;

    @Column(name = "order_message", length = MESSAGE_LENGTH)
    private String orderMessage;

    @Column(name = "document_id")
    private UUID documentId;

    @Column(name = "document_number", length = 60)
    private String documentNumber;

    @Column(name = "document_differs", nullable = false)
    private boolean documentDiffers;

    @Column(name = "difference_notified_at")
    private Instant differenceNotifiedAt;

    /** Ponowne przeliczenie po sporze: ilości linii to zmiany ze znakiem wobec wcześniejszego przyjęcia. */
    @Column(nullable = false, updatable = false)
    private boolean recount;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "counted_by")
    private AppUser countedBy;

    @Column(name = "counted_at")
    private Instant countedAt;

    /** Kolektor, z którego przyszła MM; wtedy bez osoby. */
    @Column(name = "device_name", length = 100, updatable = false)
    private String deviceName;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "approved_by")
    private AppUser approvedBy;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cancelled_by")
    private AppUser cancelledBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    /** „Wprowadzone ręcznie”: MM jest w Mercalys bez makra. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "entered_by")
    private AppUser enteredBy;

    @Column(name = "entered_at")
    private Instant enteredAt;

    @Column(name = "entered_note", length = MESSAGE_LENGTH)
    private String enteredNote;

    /** Dokument z Mercalys wskazała osoba, a nie raport dokumentów. */
    @Column(name = "document_chosen", nullable = false)
    private boolean documentChosen;

    /** „To ta MM”: przyjęcie bez wydania połączyła z MM drugiego sklepu osoba. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "linked_by")
    private AppUser linkedBy;

    @Column(name = "linked_at")
    private Instant linkedAt;

    /** Sklep wskazany przy dokumencie razem z połączeniem. */
    @Column(name = "linked_target_id")
    private UUID linkedTargetId;

    /** Przyjęcie drugiego sklepu, do którego powstaje to wydanie. */
    @Column(name = "receipt_note_id")
    private UUID receiptNoteId;

    protected TransferNote() {
    }

    public TransferNote(UUID storeId, AppUser createdBy) {
        this.storeId = storeId;
        this.kind = TransferNoteKind.ISSUE;
        this.createdBy = createdBy;
        this.createdAt = Instant.now();
    }

    /** Wycofanie albo poprawa MM z aplikacji ({@code noteId}) albo dokumentu z raportu ({@code documentId}). */
    public static TransferNote reversal(UUID storeId, UUID noteId, UUID documentId, String number, AppUser createdBy) {
        TransferNote note = new TransferNote(storeId, createdBy);
        note.kind = TransferNoteKind.REVERSAL;
        note.sourceNoteId = noteId;
        note.sourceDocumentId = documentId;
        note.sourceNumber = number;
        return note;
    }

    /** MM wysłana z kolektora: nikt się na nim nie loguje, więc zostaje jego nazwa. */
    public static TransferNote fromDevice(UUID storeId, String device) {
        TransferNote note = new TransferNote(storeId, null);
        note.deviceName = cut(device, 100);
        return note;
    }

    /**
     * Przyjęcie towaru z innego sklepu policzone przez magazyniera; MM, której dotyczy, wskazuje {@link #source}.
     * {@code recount}: ponowne przeliczenie, linie to zmiany wobec wcześniejszego przyjęcia.
     */
    public static TransferNote receipt(UUID storeId, boolean recount, AppUser countedBy) {
        TransferNote note = new TransferNote(storeId, countedBy);
        note.kind = TransferNoteKind.RECEIPT;
        note.recount = recount;
        note.countedBy = countedBy;
        note.countedAt = note.createdAt;
        return note;
    }

    /** Przyjęcie zrobione w Mercalys bez liczenia w aplikacji; {@code reason}: opis, gdy nie ma dokumentu. */
    public static TransferNote confirmation(UUID storeId, String reason, AppUser by) {
        TransferNote note = new TransferNote(storeId, by);
        note.kind = TransferNoteKind.RECEIPT;
        note.approve(null, 0, by);
        note.enter(by);
        note.enteredNote = cut(reason, MESSAGE_LENGTH);
        return note;
    }

    /** MM drugiego sklepu, którą to przyjęcie potwierdza; same {@code null} = przyjęte bez wydania. */
    public void source(UUID noteId, UUID document, String number) {
        sourceNoteId = noteId;
        sourceDocumentId = document;
        sourceNumber = number;
    }

    /** „To ta MM”: przyjęcie bez wydania dostaje MM drugiego sklepu. */
    public void link(UUID noteId, UUID document, String number, UUID target, AppUser by) {
        source(noteId, document, number);
        linkedTargetId = target;
        linkedBy = by;
        linkedAt = Instant.now();
    }

    public void unlink() {
        source(null, null, null);
        linkedTargetId = null;
        linkedBy = null;
        linkedAt = null;
    }

    /** Wydanie do przyjęcia, które drugi sklep ma już w Mercalys. */
    public void forReceipt(UUID receipt) {
        receiptNoteId = receipt;
    }

    public void target(UUID store, String name) {
        targetStoreId = store;
        targetName = cut(name, NAME_LENGTH);
    }

    public void order(UUID order, LocalDate delivery) {
        deliOrderId = order;
        deliveryDate = delivery;
    }

    public void approve(String file, int printed, AppUser by) {
        fileName = file;
        copies = printed;
        approvedBy = by;
        approvedAt = Instant.now();
    }

    public void sent(UUID job) {
        macroJobId = job;
        failure = null;
    }

    public void failed(String reason) {
        failure = cut(reason, MESSAGE_LENGTH);
    }

    public void orderMessage(String message) {
        orderMessage = cut(message, MESSAGE_LENGTH);
    }

    public void document(UUID document, String number) {
        documentId = document;
        documentNumber = number;
    }

    /** Dokument przyjęcia z raportu z innymi ilościami niż w aplikacji. */
    public void differentDocument(UUID document, String number) {
        document(document, number);
        documentDiffers = true;
    }

    /** MM jest już w Mercalys bez makra. */
    public void enter(AppUser by) {
        enteredBy = by;
        enteredAt = Instant.now();
        failure = null;
    }

    /** Osoba wskazała dokument, którym ta MM weszła do Mercalys. */
    public void choose(UUID document, String number, AppUser by) {
        document(document, number);
        documentChosen = true;
        enter(by);
    }

    /** Cofnięcie „Wprowadzone ręcznie”. Przeliczona MM bez pliku wraca do „Przyjmij MM”. */
    public void undoEntered() {
        enteredBy = null;
        enteredAt = null;
        differenceNotifiedAt = null;
        if (documentChosen) {
            documentId = null;
            documentNumber = null;
            documentChosen = false;
        }
        if (fileName == null) {
            approvedBy = null;
            approvedAt = null;
        }
    }

    public void differenceNotified() {
        differenceNotifiedAt = Instant.now();
    }

    public void cancel(AppUser by) {
        cancelledBy = by;
        cancelledAt = Instant.now();
    }

    public void restore() {
        cancelledBy = null;
        cancelledAt = null;
    }

    private static String cut(String text, int length) {
        return text == null || text.length() <= length ? text : text.substring(0, length);
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public TransferNoteKind getKind() {
        return kind;
    }

    public UUID getTargetStoreId() {
        return targetStoreId;
    }

    public String getTargetName() {
        return targetName;
    }

    public UUID getDeliOrderId() {
        return deliOrderId;
    }

    public LocalDate getDeliveryDate() {
        return deliveryDate;
    }

    public UUID getSourceNoteId() {
        return sourceNoteId;
    }

    public UUID getSourceDocumentId() {
        return sourceDocumentId;
    }

    public String getSourceNumber() {
        return sourceNumber;
    }

    public String getFileName() {
        return fileName;
    }

    public Integer getCopies() {
        return copies;
    }

    public UUID getMacroJobId() {
        return macroJobId;
    }

    public String getFailure() {
        return failure;
    }

    public String getOrderMessage() {
        return orderMessage;
    }

    public UUID getDocumentId() {
        return documentId;
    }

    public String getDocumentNumber() {
        return documentNumber;
    }

    public boolean isDocumentDiffers() {
        return documentDiffers;
    }

    public Instant getDifferenceNotifiedAt() {
        return differenceNotifiedAt;
    }

    public boolean isRecount() {
        return recount;
    }

    /** Ilości linii są zmianami ze znakiem, a nie całym stanem MM. */
    public boolean hasSignedLines() {
        return kind == TransferNoteKind.REVERSAL || recount;
    }

    public AppUser getCountedBy() {
        return countedBy;
    }

    public Instant getCountedAt() {
        return countedAt;
    }

    public String getDeviceName() {
        return deviceName;
    }

    /** Kto utworzył albo zatwierdził MM: osoba albo kolektor. */
    public String getAuthorName() {
        AppUser author = approvedBy != null ? approvedBy : createdBy;
        return author != null ? author.getDisplayName() : deviceName == null ? null : "Kolektor " + deviceName;
    }

    /** Osoba, na którą zapisują się powiązania MM; {@code null}, gdy zrobił ją kolektor. */
    public UUID getApprovedById() {
        return approvedBy == null ? null : approvedBy.getId();
    }

    public AppUser getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public AppUser getApprovedBy() {
        return approvedBy;
    }

    public Instant getApprovedAt() {
        return approvedAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public Instant getEnteredAt() {
        return enteredAt;
    }

    public String getEnteredNote() {
        return enteredNote;
    }

    public AppUser getLinkedBy() {
        return linkedBy;
    }

    public Instant getLinkedAt() {
        return linkedAt;
    }

    public UUID getLinkedTargetId() {
        return linkedTargetId;
    }

    public UUID getReceiptNoteId() {
        return receiptNoteId;
    }

    /** Przyjęcie, do którego nie wiadomo, kto wydał towar. */
    public boolean isUnissued() {
        return kind == TransferNoteKind.RECEIPT && sourceNoteId == null && sourceDocumentId == null;
    }

    public boolean isDocumentChosen() {
        return documentChosen;
    }

    /** Przyjęcie potwierdzone bez liczenia w aplikacji. */
    public boolean isConfirmation() {
        return kind == TransferNoteKind.RECEIPT && enteredAt != null && countedAt == null;
    }
}
