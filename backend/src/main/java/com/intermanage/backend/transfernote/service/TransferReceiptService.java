package com.intermanage.backend.transfernote.service;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.entity.DocumentTransferTarget;
import com.intermanage.backend.document.repository.DocumentTransferTargetRepository;
import com.intermanage.backend.document.service.DocumentTransferService;
import com.intermanage.backend.transfernote.component.TransferLedger;
import com.intermanage.backend.transfernote.component.TransferNoteStates;
import com.intermanage.backend.transfernote.component.TransferNotices;
import com.intermanage.backend.transfernote.dto.TransferMovement;
import com.intermanage.backend.transfernote.entity.TransferNote;
import com.intermanage.backend.transfernote.entity.TransferNoteKind;
import com.intermanage.backend.transfernote.repository.TransferNoteRepository;

/** Co się dzieje, gdy MM weszła do Mercalys: wpis w Dokumentach przyjmującego i powiadomienia o różnicach. */
@Service
public class TransferReceiptService {

    private static final Logger log = LoggerFactory.getLogger(TransferReceiptService.class);

    private final TransferLedger ledger;
    private final TransferNoteStates states;
    private final TransferNoteRepository notes;
    private final DocumentTransferTargetRepository targets;
    private final DocumentTransferService transfers;
    private final TransferNotices notices;
    private final TransactionTemplate transaction;

    public TransferReceiptService(TransferLedger ledger, TransferNoteStates states, TransferNoteRepository notes,
            DocumentTransferTargetRepository targets, DocumentTransferService transfers, TransferNotices notices,
            TransactionTemplate transaction) {
        this.ledger = ledger;
        this.states = states;
        this.notes = notes;
        this.targets = targets;
        this.transfers = transfers;
        this.notices = notices;
        this.transaction = transaction;
    }

    /** MM weszła do Mercalys: drugi sklep od razu to widzi, a przy różnicy wydający dostaje powiadomienie. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.PROTOCOL) {
            return;
        }
        Thread.ofVirtual().name("transfer-note-" + event.jobId()).start(() -> {
            try {
                UUID id = transaction.execute(status -> notes.findByMacroJobId(event.jobId())
                        .map(TransferNote::getId).orElse(null));
                if (id != null) {
                    settle(id, event.status() == AgentMacroStatus.DONE, false);
                }
            } catch (RuntimeException e) {
                log.warn("MM po makrze {}", event.jobId(), e);
            }
        });
    }

    /** Przyjęcie bez towaru kończy się od razu, bez makra. */
    @EventListener
    public void afterEmptyReceipt(TransferNoteService.Settled event) {
        try {
            settle(event.noteId(), true, false);
        } catch (RuntimeException e) {
            log.warn("MM bez towaru {}", event.noteId(), e);
        }
    }

    /**
     * MM zmieniła stan: odświeża drugi sklep, a gdy jest już w Mercalys, uzupełnia Dokumenty i zgłasza różnicę.
     * {@code again}: różnica z raportu dokumentów jest nowa, choć o wcześniejszej już pisaliśmy.
     */
    void settle(UUID id, boolean done, boolean again) {
        UUID other = transaction.execute(status -> notes.findById(id).map(TransferNote::getTargetStoreId).orElse(null));
        if (other == null) {
            return;
        }
        notices.changed(other);
        if (!done) {
            return;
        }
        transaction.executeWithoutResult(status -> {
            TransferNote note = notes.findById(id).orElseThrow();
            if (note.getKind() == TransferNoteKind.ISSUE || !states.done(note)) {
                return;
            }
            boolean corrects = note.getKind() == TransferNoteKind.REVERSAL && note.getSourceNoteId() != null
                    && notes.findById(note.getSourceNoteId()).filter(source -> source.getKind()
                            == TransferNoteKind.RECEIPT).isPresent();
            if (corrects) {
                // Korekta przyjęcia bez wydania zamyka je, a drugi sklep nie ma czego poprawiać.
                return;
            }
            boolean unissued = note.getSourceNoteId() == null && note.getSourceDocumentId() == null;
            TransferLedger.Movement movement = !unissued
                    ? ledger.find(note.getStoreId(), note.getSourceNoteId(), note.getSourceDocumentId(), null)
                    : note.getKind() == TransferNoteKind.RECEIPT ? ledger.find(note.getStoreId(), null, null, id)
                            : null;
            if (movement != null && movement.summary().unresolved()
                    && (again || note.getDifferenceNotifiedAt() == null)) {
                note.differenceNotified();
                notify(movement);
            }
        });
        // Osobno: przypięcie w Dokumentach nie może cofnąć powiadomienia.
        syncDocuments(id);
    }

    /** Wpis w Dokumentach przyjmującego: wprowadzony, a po raporcie z przypiętym dokumentem przyjęcia. */
    private void syncDocuments(UUID id) {
        record Entry(UUID storeId, UUID targetId, UUID documentId, UUID userId, boolean entered) {
        }
        List<Entry> entries = transaction.execute(status -> {
            TransferNote note = notes.findById(id).orElseThrow();
            UUID issueId = note.getKind() == TransferNoteKind.ISSUE ? id : note.getSourceNoteId();
            UUID documentId = issueId == null ? note.getSourceDocumentId()
                    : notes.findById(issueId).map(TransferNote::getDocumentId).orElse(null);
            DocumentTransferTarget target = documentId == null ? null : targets.findActive(documentId).orElse(null);
            if (target == null || target.getReceipt() != null) {
                return List.<Entry>of();
            }
            // Przyjęcie bez towaru nie ma pliku ani dokumentu w Mercalys.
            return notes.findReceipts(issueId == null ? List.of() : List.of(issueId), List.of(documentId)).stream()
                    .filter(receipt -> receipt.getApprovedById() != null && states.done(receipt)).limit(1)
                    .map(receipt -> new Entry(receipt.getStoreId(), target.getId(), receipt.getDocumentId(),
                            receipt.getApprovedById(), target.getEnteredAt() != null)).toList();
        });
        for (Entry entry : entries) {
            try {
                if (entry.documentId() != null) {
                    transfers.attachReceipt(entry.storeId(), entry.targetId(), entry.documentId(), entry.userId());
                } else if (!entry.entered()) {
                    transfers.markEntered(entry.storeId(), entry.targetId(), true, entry.userId());
                }
            } catch (ApiException e) {
                log.info("Przyjęcie MM {} niepodpięte w Dokumentach: {}", id, e.getMessage());
            }
        }
    }

    /** Różnicę wprowadza u siebie sklep wydający, więc powiadomienie jest dla niego (i dla autora MM). */
    private void notify(TransferLedger.Movement movement) {
        TransferMovement summary = movement.summary();
        boolean unissued = summary.status() == TransferMovement.Status.UNISSUED;
        long wrong = summary.lines().stream().filter(line -> line.difference().signum() != 0).count();
        UUID subject = summary.noteId() != null ? summary.noteId()
                : summary.documentId() != null ? summary.documentId() : summary.receiptId();
        notices.send(summary.fromStoreId(), TransferNotices.Audience.OFFICE, subject,
                unissued ? "Przyjęta MM bez wydania" : "Różnica na " + TransferLedger.named(summary.number()),
                unissued ? summary.toStore() + " przyjął towar bez wydania. Wskaż swoją MM albo ją utwórz"
                        : summary.toStore() + " przyjął inną ilość, pozycji: " + wrong
                                + ". Wprowadź poprawki albo poproś o ponowne przeliczenie",
                movement.note() == null || unissued ? List.of()
                        : java.util.stream.Stream.of(movement.note().getApprovedById()).filter(Objects::nonNull)
                                .toList());
    }
}
