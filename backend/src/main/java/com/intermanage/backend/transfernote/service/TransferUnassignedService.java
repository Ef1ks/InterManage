package com.intermanage.backend.transfernote.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.repository.DocumentTransferTargetRepository;
import com.intermanage.backend.document.service.DocumentTransferService;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.transfernote.component.TransferDocuments;
import com.intermanage.backend.transfernote.component.TransferLedger;
import com.intermanage.backend.transfernote.component.TransferNotices;
import com.intermanage.backend.transfernote.component.TransferStores;
import com.intermanage.backend.transfernote.dto.TransferManual;
import com.intermanage.backend.transfernote.dto.TransferMovement;
import com.intermanage.backend.transfernote.entity.TransferDismissedDocument;
import com.intermanage.backend.transfernote.entity.TransferNoteKind;
import com.intermanage.backend.transfernote.repository.TransferControlStartRepository;
import com.intermanage.backend.transfernote.repository.TransferDismissedDocumentRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteRepository;

/** „Wystawione w Mercalys, wskaż sklep”: wydania z raportu, o których drugi sklep jeszcze nie wie. */
@Service
public class TransferUnassignedService {

    private final TransferDocuments documents;
    private final TransferStores stores;
    private final TransferLedger ledger;
    private final TransferNoteRepository notes;
    private final TransferDismissedDocumentRepository dismissed;
    private final TransferControlStartRepository controlStart;
    private final DocumentTransferTargetRepository targets;
    private final DocumentTransferService transfers;
    private final TransferNoteService service;
    private final TransferNotices notices;
    private final AppUserRepository users;
    private final TransactionTemplate transaction;

    public TransferUnassignedService(TransferDocuments documents, TransferStores stores, TransferLedger ledger,
            TransferNoteRepository notes, TransferDismissedDocumentRepository dismissed,
            TransferControlStartRepository controlStart, DocumentTransferTargetRepository targets,
            DocumentTransferService transfers, TransferNoteService service, TransferNotices notices,
            AppUserRepository users, TransactionTemplate transaction) {
        this.documents = documents;
        this.stores = stores;
        this.ledger = ledger;
        this.notes = notes;
        this.dismissed = dismissed;
        this.controlStart = controlStart;
        this.targets = targets;
        this.transfers = transfers;
        this.service = service;
        this.notices = notices;
        this.users = users;
        this.transaction = transaction;
    }

    private record Found(List<Document> open, Map<Document, TransferDismissedDocument> dismissed) {
    }

    /** Wydania od początku kontroli ilości (najwyżej 60 dni wstecz), od najnowszego. */
    private Found found(UUID storeId) {
        if (stores.allowed(storeId).isEmpty()) {
            return new Found(List.of(), Map.of());
        }
        LocalDate start = controlStart.day();
        LocalDate recent = LocalDate.now(StoreTime.ZONE).minusDays(TransferDocuments.SEARCH_DAYS);
        List<Document> issues = documents.issues(storeId, start.isAfter(recent) ? start : recent);
        if (issues.isEmpty()) {
            return new Found(List.of(), Map.of());
        }
        List<UUID> ids = TransferDocuments.ids(issues);
        Set<UUID> pointed = targets.findActive(ids).stream().map(target -> target.getDocument().getId())
                .collect(Collectors.toSet());
        Map<UUID, TransferDismissedDocument> rejected = dismissed.findActive(ids).stream()
                .collect(Collectors.toMap(TransferDismissedDocument::getDocumentId, one -> one));
        // MM z aplikacji, której dokumentu raport nie rozpoznał na pewno, to nie jest nowa MM.
        List<Map<String, BigDecimal>> own = notes.findApproved(storeId,
                        TransferNoteService.daysAgo(TransferDocuments.SEARCH_DAYS)).stream()
                .filter(note -> note.getKind() == TransferNoteKind.ISSUE && note.getDocumentId() == null)
                .map(documents::quantities).toList();
        List<Document> open = new ArrayList<>();
        Map<Document, TransferDismissedDocument> hidden = new HashMap<>();
        issues.stream().filter(document -> !pointed.contains(document.getId()))
                .sorted(Comparator.comparing(Document::getDocumentDate).reversed()).forEach(document -> {
                    Map<String, BigDecimal> quantities = TransferDocuments.quantities(document);
                    TransferDismissedDocument one = rejected.get(document.getId());
                    if (one != null) {
                        hidden.put(document, one);
                    } else if (!quantities.isEmpty() && !own.contains(quantities)) {
                        open.add(document);
                    }
                });
        return new Found(open, hidden);
    }

    int count(UUID storeId) {
        return found(storeId).open().size();
    }

    public TransferManual.Unassigned list(UUID storeId) {
        return transaction.execute(status -> {
            Found found = found(storeId);
            record Received(Store store, Document document, Map<String, BigDecimal> quantities) {
            }
            List<Received> received = new ArrayList<>();
            if (!found.open().isEmpty()) {
                // Przyjęcie bywa wprowadzone dzień przed wydaniem.
                LocalDate from = found.open().getLast().getDocumentDate().toLocalDate().minusDays(1);
                for (Store store : stores.allowed(storeId)) {
                    documents.receipts(store.getId(), from).forEach(document -> received.add(new Received(store,
                            document, TransferDocuments.byEan(document, true))));
                }
            }
            List<TransferManual.IssuedDocument> open = found.open().stream().map(document -> {
                Map<String, BigDecimal> wanted = TransferDocuments.byEan(document, false);
                List<Received> same = received.stream().filter(one -> one.quantities().equals(wanted)).toList();
                // Dwa sklepy z tym samym towarem: podpowiedź byłaby zgadywaniem.
                Received one = same.stream().map(match -> match.store().getId()).distinct().count() == 1
                        ? same.getFirst() : null;
                return response(document, one == null ? null : one.store(),
                        one == null ? null : one.document().getNumber(), null);
            }).toList();
            return new TransferManual.Unassigned(open, found.dismissed().entrySet().stream()
                    .sorted(Comparator.comparing((Map.Entry<Document, TransferDismissedDocument> entry) -> entry
                            .getKey().getDocumentDate()).reversed())
                    .map(entry -> response(entry.getKey(), null, null,
                            entry.getValue().getCreatedBy().getDisplayName())).toList());
        });
    }

    private static TransferManual.IssuedDocument response(Document document, Store store, String number,
            String dismissedBy) {
        return new TransferManual.IssuedDocument(document.getId(), document.getNumber(),
                document.getDocumentDate().toLocalDate(), document.getLines().stream()
                        .filter(line -> line.getQuantity() != null)
                        .map(line -> new TransferManual.Line(line.getItm8(), line.getEan(), line.getName(),
                                line.getUnit(), line.getQuantity())).toList(),
                store == null ? null : store.getId(), store == null ? null : TransferLedger.label(store), number,
                dismissedBy);
    }

    /** Sklep dla MM wystawionej w Mercalys: od razu jest u niego do przeliczenia. */
    public void assign(UUID storeId, UUID documentId, UUID targetStoreId, UUID userId) {
        TransferMovement movement = transaction.execute(status -> {
            service.lock(storeId);
            if (found(storeId).open().stream().noneMatch(document -> document.getId().equals(documentId))) {
                throw ApiException.conflict("Ta MM ma już wskazany sklep albo jest odrzucona. Odśwież listę");
            }
            if (stores.allowed(storeId).stream().noneMatch(store -> store.getId().equals(targetStoreId))) {
                throw ApiException.badRequest("Tego sklepu nie można wybrać: MM jest tylko między sklepami tej samej "
                        + "firmy");
            }
            transfers.setTarget(storeId, DocumentType.MM.name(), documentId, targetStoreId, userId);
            return ledger.find(storeId, null, documentId, null).summary();
        });
        notices.changed(storeId);
        if (movement.status() == TransferMovement.Status.WAITING && !movement.legacy()) {
            transaction.executeWithoutResult(status -> notices.send(targetStoreId, TransferNotices.Audience.COUNTING,
                    documentId, "MM do przeliczenia", movement.fromStore() + " wysłał towar: "
                            + TransferLedger.named(movement.number()) + ", pozycji " + movement.lines().size()));
        } else {
            notices.changed(targetStoreId);
        }
    }

    /** Cofnięcie wskazania sklepu, dopóki nikt nie przeliczył towaru. */
    public void unassign(UUID storeId, UUID documentId, UUID userId) {
        UUID other = transaction.execute(status -> {
            TransferMovement movement = ledger.find(storeId, null, documentId, null).summary();
            if (!storeId.equals(movement.fromStoreId()) || movement.noteId() != null) {
                throw ApiException.conflict("Sklep można zmienić tylko przy MM wystawionej w Mercalys");
            }
            service.lockAll(storeId, movement.toStoreId());
            if (ledger.find(storeId, null, documentId, null).summary().status() != TransferMovement.Status.WAITING) {
                throw ApiException.conflict(movement.toStore() + " przeliczył już tę MM, więc sklepu nie można cofnąć");
            }
            transfers.cancel(storeId, DocumentType.MM.name(), documentId, userId);
            return movement.toStoreId();
        });
        notices.changed(storeId, other);
    }

    /** „To nie jest MM dla sklepu” i cofnięcie tego. */
    public void dismiss(UUID storeId, UUID documentId, boolean value, UUID userId) {
        transaction.executeWithoutResult(status -> {
            service.lock(storeId);
            Found found = found(storeId);
            if (value) {
                if (found.dismissed().keySet().stream().anyMatch(document -> document.getId().equals(documentId))) {
                    return;
                }
                if (found.open().stream().noneMatch(document -> document.getId().equals(documentId))) {
                    throw ApiException.conflict("Ta MM ma już wskazany sklep. Odśwież listę");
                }
                dismissed.save(new TransferDismissedDocument(documentId, users.getReferenceById(userId)));
            } else {
                found.dismissed().entrySet().stream().filter(entry -> entry.getKey().getId().equals(documentId))
                        .forEach(entry -> entry.getValue().remove(users.getReferenceById(userId)));
            }
        });
        notices.changed(storeId);
    }
}
