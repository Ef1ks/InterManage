package com.intermanage.backend.transfernote.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.repository.DocumentTransferTargetRepository;
import com.intermanage.backend.document.service.DocumentTransferService;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.transfernote.component.TransferDocuments;
import com.intermanage.backend.transfernote.component.TransferGoods;
import com.intermanage.backend.transfernote.component.TransferLedger;
import com.intermanage.backend.transfernote.component.TransferNotices;
import com.intermanage.backend.transfernote.component.TransferStores;
import com.intermanage.backend.transfernote.dto.TransferManual;
import com.intermanage.backend.transfernote.dto.TransferMovement;
import com.intermanage.backend.transfernote.entity.TransferDismissedDocument;
import com.intermanage.backend.transfernote.entity.TransferNote;
import com.intermanage.backend.transfernote.repository.TransferControlStartRepository;
import com.intermanage.backend.transfernote.repository.TransferDismissedDocumentRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteRepository;

/** „Wskaż sklep”: wydania i przyjęcia zrobione prosto w Mercalys, o których drugi sklep jeszcze nie wie. */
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
    private final TransferManualService manual;
    private final TransferReceiptService receipts;
    private final TransferNotices notices;
    private final AppUserRepository users;
    private final TransactionTemplate transaction;

    public TransferUnassignedService(TransferDocuments documents, TransferStores stores, TransferLedger ledger,
            TransferNoteRepository notes, TransferDismissedDocumentRepository dismissed,
            TransferControlStartRepository controlStart, DocumentTransferTargetRepository targets,
            DocumentTransferService transfers, TransferNoteService service, TransferManualService manual,
            TransferReceiptService receipts, TransferNotices notices, AppUserRepository users,
            TransactionTemplate transaction) {
        this.documents = documents;
        this.stores = stores;
        this.ledger = ledger;
        this.notes = notes;
        this.dismissed = dismissed;
        this.controlStart = controlStart;
        this.targets = targets;
        this.transfers = transfers;
        this.service = service;
        this.manual = manual;
        this.receipts = receipts;
        this.notices = notices;
        this.users = users;
        this.transaction = transaction;
    }

    private record Found(List<Document> open, Map<Document, TransferDismissedDocument> dismissed) {
    }

    /** Kierunek dokumentu w sklepie, który go zrobił. */
    private enum Side {
        ISSUE, RECEIPT
    }

    /** Dokumenty od początku kontroli ilości, od najnowszego; dopóki nie mają pary, nie znikają z wiekiem. */
    private Found found(UUID storeId, Side side) {
        return found(storeId, side, controlStart.day());
    }

    private Found found(UUID storeId, Side side, LocalDate from) {
        if (stores.allowed(storeId).isEmpty()) {
            return new Found(List.of(), Map.of());
        }
        List<Document> issues = side == Side.ISSUE ? documents.issues(storeId, from)
                : documents.receipts(storeId, from);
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
                        from.atStartOfDay(StoreTime.ZONE).toInstant()).stream()
                .filter(note -> note.getDocumentId() == null)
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

    int countIssues(UUID storeId) {
        return found(storeId, Side.ISSUE).open().size();
    }

    int countReceipts(UUID storeId) {
        return found(storeId, Side.RECEIPT).open().size();
    }

    /** Wydania bez wskazanego sklepu od podanego dnia. Wołać w transakcji. */
    List<Document> issues(UUID storeId, LocalDate from) {
        return found(storeId, Side.ISSUE, from).open();
    }

    /** Wszystko, przy czym trzeba wskazać sklep. Wołać w transakcji. */
    List<Document> open(UUID storeId) {
        return Stream.concat(found(storeId, Side.ISSUE).open().stream(),
                found(storeId, Side.RECEIPT).open().stream()).toList();
    }

    /** Druga strona MM w innym sklepie, z której bierze się podpowiedź. */
    private record Other(Store store, String number, Map<String, BigDecimal> goods) {
    }

    public TransferManual.Unassigned list(UUID storeId) {
        return transaction.execute(status -> {
            Found issues = found(storeId, Side.ISSUE);
            Found received = found(storeId, Side.RECEIPT);
            List<Other> receiving = issues.open().isEmpty() ? List.of() : receiving(storeId, from(issues.open()));
            List<Other> issuing = received.open().isEmpty() ? List.of() : issuing(storeId, from(received.open()));
            return new TransferManual.Unassigned(
                    issues.open().stream().map(document -> suggested(document, false, receiving)).toList(),
                    received.open().stream().map(document -> suggested(document, true, issuing)).toList(),
                    Stream.concat(dismissed(issues, false), dismissed(received, true)).sorted(Comparator.comparing(
                            TransferManual.IssuedDocument::date).reversed()).toList());
        });
    }

    /** Druga strona bywa wprowadzona dzień wcześniej. */
    private static LocalDate from(List<Document> open) {
        return open.getLast().getDocumentDate().toLocalDate().minusDays(1);
    }

    private List<Other> receiving(UUID storeId, LocalDate from) {
        List<Other> result = new ArrayList<>();
        for (Store store : stores.allowed(storeId)) {
            documents.receipts(store.getId(), from).forEach(document -> result.add(new Other(store,
                    document.getNumber(), TransferGoods.of(document, true))));
        }
        for (TransferLedger.Movement movement : ledger.unpaired(storeId)) {
            store(storeId, movement.summary().toStoreId()).ifPresent(store -> result.add(new Other(store,
                    movement.summary().number(), TransferGoods.of(movement.items(), TransferLedger.Item::received))));
        }
        return result;
    }

    private List<Other> issuing(UUID storeId, LocalDate from) {
        List<Other> result = new ArrayList<>();
        for (Store store : stores.allowed(storeId)) {
            issues(store.getId(), from).forEach(document -> result.add(new Other(store, document.getNumber(),
                    TransferGoods.of(document, false))));
        }
        for (TransferLedger.Movement movement : ledger.waiting(storeId)) {
            store(storeId, movement.summary().fromStoreId()).ifPresent(store -> result.add(new Other(store,
                    movement.summary().number(), TransferGoods.of(movement.items(), TransferLedger.Item::issued))));
        }
        return result;
    }

    private Optional<Store> store(UUID storeId, UUID other) {
        return stores.allowed(storeId).stream().filter(store -> store.getId().equals(other)).findFirst();
    }

    private static TransferManual.IssuedDocument suggested(Document document, boolean receipt, List<Other> others) {
        Map<String, BigDecimal> wanted = TransferGoods.of(document, receipt);
        List<Other> same = others.stream().filter(one -> one.goods().equals(wanted)).toList();
        // Dwa sklepy z tym samym towarem: podpowiedź byłaby zgadywaniem.
        Other one = same.stream().map(match -> match.store().getId()).distinct().count() == 1 ? same.getFirst() : null;
        return response(document, receipt, one, null);
    }

    private static Stream<TransferManual.IssuedDocument> dismissed(Found found, boolean receipt) {
        return found.dismissed().entrySet().stream()
                .map(entry -> response(entry.getKey(), receipt, null, entry.getValue()));
    }

    private static TransferManual.IssuedDocument response(Document document, boolean receipt, Other suggested,
            TransferDismissedDocument dismissed) {
        return new TransferManual.IssuedDocument(document.getId(), document.getNumber(),
                document.getDocumentDate().toLocalDate(), document.getLines().stream()
                        .filter(line -> line.getQuantity() != null)
                        .map(line -> new TransferManual.Line(line.getItm8(), line.getEan(), line.getName(),
                                line.getUnit(), receipt ? line.getQuantity().negate() : line.getQuantity())).toList(),
                suggested == null ? null : suggested.store().getId(),
                suggested == null ? null : TransferLedger.label(suggested.store()),
                suggested == null ? null : suggested.number(),
                dismissed == null ? null : dismissed.getCreatedBy().getDisplayName(),
                dismissed == null ? null : dismissed.getDescription(), receipt);
    }

    /** Sklep dla MM wystawionej w Mercalys: od razu jest u niego do przeliczenia. */
    public void assign(UUID storeId, UUID documentId, UUID targetStoreId, UUID userId) {
        TransferMovement movement = transaction.execute(status -> {
            service.lock(storeId);
            if (issues(storeId, controlStart.day()).stream()
                    .noneMatch(document -> document.getId().equals(documentId))) {
                throw ApiException.conflict("Ta MM ma już wskazany sklep albo jest odrzucona. Odśwież listę");
            }
            requireAllowed(storeId, targetStoreId);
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

    private Store requireAllowed(UUID storeId, UUID other) {
        return store(storeId, other).orElseThrow(() -> ApiException.badRequest(
                "Tego sklepu nie można wybrać: MM jest tylko między sklepami tej samej firmy"));
    }

    /** Sklep, od którego przyszedł towar przyjęty prosto w Mercalys: teraz ma wskazać albo zrobić swoje wydanie. */
    public TransferMovement assignReceipt(UUID storeId, UUID documentId, UUID fromStoreId, UUID userId) {
        UUID id = transaction.execute(status -> {
            service.lockAll(storeId, fromStoreId);
            Document document = found(storeId, Side.RECEIPT).open().stream()
                    .filter(one -> one.getId().equals(documentId)).findFirst().orElseThrow(() -> ApiException.conflict(
                            "To przyjęcie ma już wskazany sklep albo jest zamknięte. Odśwież listę"));
            Store from = requireAllowed(storeId, fromStoreId);
            if (TransferDocuments.quantities(document).values().stream().anyMatch(value -> value.signum() > 0)) {
                throw ApiException.conflict("Na tym dokumencie towar i wchodzi, i schodzi ze stanu, więc to ruch "
                        + "wewnątrz sklepu");
            }
            return manual.receiptOnly(storeId, document, from, userId);
        });
        receipts.settle(id, true, false);
        notices.changed(storeId, fromStoreId);
        return transaction.execute(status -> ledger.find(storeId, null, null, id).summary());
    }

    /** Cofnięcie sklepu przy przyjęciu, dopóki nie ma ono pary ani korekty. */
    public void unassignReceipt(UUID storeId, UUID documentId, UUID userId) {
        UUID other = transaction.execute(status -> {
            service.lock(storeId);
            TransferNote note = notes.findReceiptsByDocument(storeId, documentId).stream()
                    .filter(one -> one.isUnissued() && one.isDocumentChosen()).findFirst()
                    .orElseThrow(() -> ApiException.conflict("To przyjęcie ma już swoją MM, więc sklepu nie można "
                            + "zmienić"));
            AppUser user = users.getReferenceById(userId);
            manual.requireUncorrected(note, user);
            notes.findDraftsForReceipt(note.getTargetStoreId(), note.getId()).forEach(draft -> draft.cancel(user));
            note.cancel(user);
            return note.getTargetStoreId();
        });
        notices.changed(storeId, other);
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

    /** „Ruch wewnątrz sklepu”: MM, która nie ma i nie będzie miała drugiego sklepu. */
    public void dismiss(UUID storeId, UUID documentId, String description, UUID userId) {
        transaction.executeWithoutResult(status -> {
            service.lock(storeId);
            if (open(storeId).stream().noneMatch(document -> document.getId().equals(documentId))) {
                throw ApiException.conflict("Ta MM ma już wskazany sklep albo jest zamknięta. Odśwież listę");
            }
            dismissed.save(new TransferDismissedDocument(documentId, description.strip(),
                    users.getReferenceById(userId)));
        });
        notices.changed(storeId);
    }

    public void restore(UUID storeId, UUID documentId, UUID userId) {
        transaction.executeWithoutResult(status -> {
            service.lock(storeId);
            Stream.of(Side.values()).flatMap(side -> found(storeId, side).dismissed().entrySet().stream())
                    .filter(entry -> entry.getKey().getId().equals(documentId))
                    .forEach(entry -> entry.getValue().remove(users.getReferenceById(userId)));
        });
        notices.changed(storeId);
    }
}
