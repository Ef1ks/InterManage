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

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", nullable = false, updatable = false)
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

    /** Przyjęcie towaru z innego sklepu; MM, której dotyczy, wskazuje {@link #source}. */
    public static TransferNote receipt(UUID storeId, AppUser createdBy) {
        TransferNote note = new TransferNote(storeId, createdBy);
        note.kind = TransferNoteKind.RECEIPT;
        return note;
    }

    /** MM drugiego sklepu, którą to przyjęcie potwierdza; same {@code null} = przyjęte bez wydania. */
    public void source(UUID noteId, UUID document, String number) {
        sourceNoteId = noteId;
        sourceDocumentId = document;
        sourceNumber = number;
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
}
