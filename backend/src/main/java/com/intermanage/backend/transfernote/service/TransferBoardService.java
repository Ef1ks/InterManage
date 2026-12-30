package com.intermanage.backend.transfernote.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.transfernote.component.TransferLedger;
import com.intermanage.backend.transfernote.dto.IncomingTransferNotes;
import com.intermanage.backend.transfernote.dto.TransferBoard;
import com.intermanage.backend.transfernote.dto.TransferMovement;
import com.intermanage.backend.transfernote.dto.TransferMovement.Status;
import com.intermanage.backend.transfernote.dto.TransferNoteResponse;
import com.intermanage.backend.transfernote.entity.TransferNote;
import com.intermanage.backend.transfernote.entity.TransferNoteKind;
import com.intermanage.backend.transfernote.repository.TransferNoteRepository;

/** Panel „MM między sklepami”: listy, liczniki i jedna MM oczami sklepu z adresu. */
@Service
public class TransferBoardService {

    /** Tyle dni wstecz szukamy MM, które ktoś ma jeszcze dokończyć (nieprzeliczone bez względu na wiek). */
    static final int OPEN_DAYS = 60;
    /** Tyle dni wstecz pokazujemy zakończone. */
    private static final int FINISHED_DAYS = 30;
    /** Porzucony szkic z rozmowy z asystentem po tylu dniach znika z listy. */
    private static final int DRAFT_DAYS = 14;
    private static final Set<Status> FINISHED = Set.of(Status.RECEIVED, Status.WITHDRAWN);

    private final TransferLedger ledger;
    private final TransferNoteService service;
    private final TransferNoteRepository notes;
    private final TransferUnassignedService unassigned;
    private final TransactionTemplate transaction;

    public TransferBoardService(TransferLedger ledger, TransferNoteService service, TransferNoteRepository notes,
            TransferUnassignedService unassigned, TransactionTemplate transaction) {
        this.ledger = ledger;
        this.service = service;
        this.notes = notes;
        this.unassigned = unassigned;
        this.transaction = transaction;
    }

    public TransferBoard board(UUID storeId) {
        return transaction.execute(status -> {
            LocalDate today = LocalDate.now(StoreTime.ZONE);
            LocalDate finished = today.minusDays(FINISHED_DAYS);
            List<TransferMovement> incoming = new ArrayList<>(waiting(storeId, finished));
            List<TransferMovement> outgoing = new ArrayList<>();
            for (TransferMovement movement : recent(storeId, today)) {
                if (closed(movement) && movement.date().isBefore(finished)) {
                    continue;
                }
                if (storeId.equals(movement.fromStoreId())) {
                    outgoing.add(movement);
                } else if (movement.status() != Status.WAITING) {
                    incoming.add(movement);
                }
            }
            List<TransferNoteResponse> drafts = notes.findDrafts(storeId, TransferNoteService.daysAgo(DRAFT_DAYS))
                    .stream().map(service::response).filter(draft -> !draft.lines().isEmpty()).toList();
            return new TransferBoard(incoming, outgoing, drafts);
        });
    }

    private static boolean closed(TransferMovement movement) {
        return FINISHED.contains(movement.status()) || movement.explanation() != null || movement.dismissal() != null;
    }

    /** Czekające bez względu na wiek; usunięte z listy znikają po {@value #FINISHED_DAYS} dniach. */
    private List<TransferMovement> waiting(UUID storeId, LocalDate finished) {
        return ledger.waiting(storeId).stream().map(TransferLedger.Movement::summary)
                .filter(movement -> movement.dismissal() == null
                        || !LocalDate.ofInstant(movement.dismissal().at(), StoreTime.ZONE).isBefore(finished))
                .toList();
    }

    /** Przyjęcia bez wydania są tu bez względu na wiek: nikt za nie jeszcze nie odpowiada. */
    private List<TransferMovement> recent(UUID storeId, LocalDate today) {
        return Stream.concat(ledger.between(storeId, today.minusDays(OPEN_DAYS), today).stream()
                        .map(TransferLedger.Movement::summary).filter(movement -> movement.status() != Status.UNISSUED),
                ledger.unpaired(storeId).stream().map(TransferLedger.Movement::summary)).toList();
    }

    public TransferBoard.Counts counts(UUID storeId) {
        return transaction.execute(status -> {
            List<TransferMovement> recent = recent(storeId, LocalDate.now(StoreTime.ZONE));
            long recounts = recent.stream().filter(movement -> movement.status() == Status.RECOUNT
                    && storeId.equals(movement.toStoreId())).count();
            long differences = recent.stream().filter(movement -> toCorrect(movement, storeId)).count();
            int drafts = (int) notes.findDrafts(storeId, TransferNoteService.daysAgo(DRAFT_DAYS)).stream()
                    .filter(TransferBoardService::unfinished).count();
            return new TransferBoard.Counts(ledger.toCount(storeId).size() + (int) recounts,
                    notes.countCounted(storeId), differences, drafts, unassigned.countIssues(storeId),
                    (int) recent.stream().filter(TransferBoardService::toPair).count(),
                    unassigned.countReceipts(storeId));
        });
    }

    /** MM z kolektora, której nie udało się od razu utworzyć: bez sklepu albo z nieznanym towarem. */
    private static boolean unfinished(TransferNote note) {
        return note.getKind() == TransferNoteKind.ISSUE && note.getDeviceName() != null;
    }

    /** Różnica, którą ten sklep ma wprowadzić u siebie. */
    static boolean toCorrect(TransferMovement movement, UUID storeId) {
        return movement.status() == Status.DIFFERENCE && movement.explanation() == null
                && movement.correctionId() == null && storeId.equals(movement.fromStoreId());
    }

    /** Przyjęcie bez wydania, które czeka na decyzję któregoś ze sklepów. */
    static boolean toPair(TransferMovement movement) {
        return movement.status() == Status.UNISSUED && movement.correctionId() == null;
    }

    public TransferMovement movement(UUID storeId, UUID noteId, UUID documentId, UUID receiptId) {
        return transaction.execute(status -> {
            TransferMovement found = ledger.find(storeId, noteId, documentId, receiptId).summary();
            return found.withCorrections(ledger.corrections(found));
        });
    }

    /** Dla starszych wersji aplikacji mobilnej: same nagłówki czekających MM, bez artykułów i ilości. */
    public IncomingTransferNotes incoming(UUID storeId) {
        return transaction.execute(status -> new IncomingTransferNotes(ledger.toCount(storeId).stream()
                .map(movement -> movement.summary().withoutLines()).toList(), List.of(), List.of()));
    }
}
