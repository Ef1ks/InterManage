package com.intermanage.backend.transfernote.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.component.PairEan;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.document.entity.DocumentLine;
import com.intermanage.backend.document.entity.DocumentTransferTarget;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.repository.DocumentTransferTargetRepository;
import com.intermanage.backend.document.service.DocumentTransferService;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.service.StoreFileQueueService;
import com.intermanage.backend.transfernote.component.NameSimilarity;
import com.intermanage.backend.transfernote.component.TransferArticles;
import com.intermanage.backend.transfernote.component.TransferDocuments;
import com.intermanage.backend.transfernote.component.TransferLedger;
import com.intermanage.backend.transfernote.component.TransferNotices;
import com.intermanage.backend.transfernote.component.TransferOwnArticles;
import com.intermanage.backend.transfernote.component.TransferQuantities;
import com.intermanage.backend.transfernote.dto.TransferManual;
import com.intermanage.backend.transfernote.dto.TransferMovement;
import com.intermanage.backend.transfernote.dto.TransferNoteRequests;
import com.intermanage.backend.transfernote.dto.TransferNoteResponse;
import com.intermanage.backend.transfernote.entity.TransferDismissal;
import com.intermanage.backend.transfernote.entity.TransferLineSource;
import com.intermanage.backend.transfernote.entity.TransferNote;
import com.intermanage.backend.transfernote.entity.TransferNoteKind;
import com.intermanage.backend.transfernote.entity.TransferNoteLine;
import com.intermanage.backend.transfernote.repository.TransferDismissalRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteLineRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteRepository;

/**
 * „Wprowadzone ręcznie”: MM, która jest w Mercalys bez makra z aplikacji. Tylko Aderon sklepu i właściciel (pilnuje
 * kontroler), z cofnięciem.
 */
@Service
public class TransferManualService {

    private static final int CANDIDATES = 30;

    private final TransferNoteService service;
    private final TransferReceiptService receipts;
    private final TransferLedger ledger;
    private final TransferDocuments documents;
    private final TransferOwnArticles own;
    private final TransferArticles articles;
    private final TransferNoteRepository notes;
    private final TransferNoteLineRepository lines;
    private final TransferDismissalRepository dismissals;
    private final DocumentTransferTargetRepository targets;
    private final DocumentTransferService transfers;
    private final AgentMacroService macros;
    private final StoreFileQueueService fileQueue;
    private final ProductRepository products;
    private final AppUserRepository users;
    private final TransferNotices notices;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;

    public TransferManualService(TransferNoteService service, TransferReceiptService receipts, TransferLedger ledger,
            TransferDocuments documents, TransferOwnArticles own, TransferArticles articles,
            TransferNoteRepository notes, TransferNoteLineRepository lines,
            TransferDismissalRepository dismissals, DocumentTransferTargetRepository targets,
            DocumentTransferService transfers, AgentMacroService macros, StoreFileQueueService fileQueue,
            ProductRepository products, AppUserRepository users, TransferNotices notices, ApplicationEventPublisher events,
            TransactionTemplate transaction) {
        this.service = service;
        this.receipts = receipts;
        this.ledger = ledger;
        this.documents = documents;
        this.own = own;
        this.articles = articles;
        this.notes = notes;
        this.lines = lines;
        this.dismissals = dismissals;
        this.targets = targets;
        this.transfers = transfers;
        this.macros = macros;
        this.fileQueue = fileQueue;
        this.products = products;
        this.users = users;
        this.notices = notices;
        this.events = events;
        this.transaction = transaction;
    }

    // --- MM z aplikacji zamiast makra ---

    /**
     * Przeliczone przyjęcie albo MM, której makro czeka lub stanęło, ktoś wprowadził w Mercalys sam. Czekające makro
     * jest anulowane, a niezapisany protokół znika z kolejki plików, żeby towar nie wszedł drugi raz.
     */
    public TransferNoteResponse enter(UUID storeId, UUID id, AppUserPrincipal principal) {
        UUID chosen = transaction.execute(status -> {
            service.lockAll(storeId, service.load(storeId, id).getTargetStoreId());
            TransferNote note = service.load(storeId, id);
            AppUser user = users.getReferenceById(principal.getId());
            switch (service.status(note)) {
                case "DRAFT" -> {
                    if (note.getKind() != TransferNoteKind.RECEIPT) {
                        throw ApiException.conflict("Najpierw utwórz tę MM");
                    }
                    TransferNoteService.requireCounted(note);
                    if (lines.findByNoteIdOrderByPosition(id).stream()
                            .anyMatch(line -> line.counts() && line.getItm8() == null)) {
                        throw ApiException.conflict("Najpierw wybierz artykuł przy nierozpoznanych pozycjach");
                    }
                    note.approve(null, 0, user);
                }
                case "WAITING", "FAILED" -> {
                    if (service.status(note).equals("WAITING") && note.getMacroJobId() != null) {
                        macros.cancel(storeId, note.getMacroJobId(), principal.getId());
                    }
                }
                case "RUNNING" -> throw ApiException.conflict("Makro już wprowadza tę MM na komputerze sklepu. Poczekaj, "
                        + "aż skończy");
                case "CANCELLED" -> throw ApiException.conflict("Ta MM jest odrzucona. Najpierw ją przywróć");
                default -> throw ApiException.conflict("Ta MM jest już w Mercalys");
            }
            if (note.getFileName() != null) {
                fileQueue.withdraw(storeId, DefaultFolders.PROTO, note.getFileName(), principal.getId());
            }
            List<Document> same = note.hasSignedLines() ? List.of() : documents.same(note);
            if (same.size() == 1) {
                note.choose(same.getFirst().getId(), same.getFirst().getNumber(), user);
            } else {
                note.enter(user);
            }
            notes.flush();
            return same.size() == 1 ? id : null;
        });
        if (chosen != null) {
            events.publishEvent(new TransferNoteService.DocumentChosen(storeId, id));
        } else {
            receipts.settle(id, true, false);
        }
        notices.changed(storeId);
        return service.get(storeId, id);
    }

    /** Cofnięcie „Wprowadzone ręcznie”, dopóki drugi sklep niczego na tej podstawie nie poprawił. */
    public TransferNoteResponse undo(UUID storeId, UUID id, UUID userId) {
        UUID other = transaction.execute(status -> {
            service.lockAll(storeId, service.load(storeId, id).getTargetStoreId());
            TransferNote note = service.load(storeId, id);
            if (note.getEnteredAt() == null || note.getCancelledAt() != null) {
                throw ApiException.conflict("Ta MM nie jest oznaczona jako wprowadzona ręcznie");
            }
            if (note.getDocumentId() != null && !note.isDocumentChosen()) {
                throw ApiException.conflict("Ta MM jest już w raporcie z Mercalys jako "
                        + TransferLedger.named(note.getDocumentNumber()) + ", więc nie można tego cofnąć");
            }
            AppUser user = users.getReferenceById(userId);
            if (note.getKind() == TransferNoteKind.RECEIPT) {
                if (note.getLinkedAt() != null) {
                    throw ApiException.conflict("Najpierw cofnij połączenie tego przyjęcia z MM");
                }
                if (note.isUnissued()) {
                    requireUncorrected(note, user);
                }
                requireUntouched(note);
                releaseTarget(note, userId);
            }
            if (note.getKind() == TransferNoteKind.ISSUE && note.isDocumentChosen()) {
                if (note.getTargetStoreId() != null && ledger.find(storeId, id, null, null).summary()
                        .status() != TransferMovement.Status.WAITING) {
                    throw ApiException.conflict(note.getTargetName() + " przeliczył już tę MM, więc nie można tego "
                            + "cofnąć");
                }
                releaseIssue(note, userId);
            }
            if (note.getFileName() != null) {
                note.undoEntered();
                fileQueue.bringBack(storeId, DefaultFolders.PROTO, note.getFileName());
                note.failed("Cofnięte „Wprowadzone ręcznie”: kliknij „Ponów”, żeby wprowadziło ją makro");
            } else if (note.getKind() == TransferNoteKind.RECEIPT && note.getCountedAt() != null) {
                note.undoEntered();
            } else {
                note.cancel(user);
            }
            return note.getTargetStoreId();
        });
        notices.changed(storeId, other);
        return service.get(storeId, id);
    }

    /** Przyjęcie bez wydania, którego nikt jeszcze nie koryguje; zaczęte szkice korekty odpadają. */
    void requireUncorrected(TransferNote receipt, AppUser user) {
        if (!notes.findReversals(receipt.getStoreId(), receipt.getId(), null).isEmpty()) {
            throw ApiException.conflict("To przyjęcie jest skorygowane albo jego korekta czeka na komputer sklepu");
        }
        notes.findUnconfirmedReversals(List.of(receipt.getId()), List.of()).forEach(draft -> draft.cancel(user));
    }

    /** Po poprawce, sporze albo „Wyjaśnione” cofnięcie przyjęcia zostawiłoby rozliczenie bez podstawy. */
    void requireUntouched(TransferNote receipt) {
        List<UUID> noteIds = Stream.of(receipt.getSourceNoteId()).filter(Objects::nonNull).toList();
        List<UUID> documentIds = Stream.of(receipt.getSourceDocumentId()).filter(Objects::nonNull).toList();
        if (noteIds.isEmpty() && documentIds.isEmpty()) {
            return;
        }
        TransferMovement movement = ledger.find(receipt.getStoreId(), receipt.getSourceNoteId(),
                receipt.getSourceDocumentId(), null).summary();
        boolean corrected = notes.findReversals(movement.fromStoreId(), movement.noteId(), movement.documentId())
                .stream().anyMatch(note -> note.getApprovedAt().isAfter(receipt.getApprovedAt()))
                // Otwarty szkic poprawek też: policzył różnicę z tego przyjęcia.
                || !notes.findUnconfirmedReversals(Stream.of(movement.noteId()).filter(Objects::nonNull).toList(),
                        Stream.of(movement.documentId()).filter(Objects::nonNull).toList()).stream()
                        .filter(note -> note.getCreatedAt().isAfter(receipt.getApprovedAt())).toList().isEmpty();
        boolean later = notes.findReceipts(noteIds, documentIds).stream()
                .anyMatch(note -> note.getCreatedAt().isAfter(receipt.getCreatedAt()));
        if (corrected || later || movement.explanation() != null
                || movement.status() == TransferMovement.Status.RECOUNT) {
            throw ApiException.conflict("Po tym przyjęciu ktoś już wyjaśnił albo poprawił ilości, więc nie można go "
                    + "cofnąć");
        }
    }

    /** Wpis w Dokumentach przyjmującego znowu czeka. */
    void releaseTarget(TransferNote receipt, UUID userId) {
        UUID documentId = receipt.getSourceDocumentId() != null ? receipt.getSourceDocumentId()
                : receipt.getSourceNoteId() == null ? null
                        : notes.findById(receipt.getSourceNoteId()).map(TransferNote::getDocumentId).orElse(null);
        DocumentTransferTarget target = documentId == null ? null : targets.findActive(documentId).orElse(null);
        if (target == null) {
            return;
        }
        if (target.getReceipt() != null && target.getReceipt().getDocument().getId().equals(receipt.getDocumentId())) {
            transfers.detachReceipt(receipt.getStoreId(), target.getId(), userId);
        }
        if (target.getEnteredAt() != null) {
            transfers.markEntered(receipt.getStoreId(), target.getId(), false, userId);
        }
    }

    /** Sklep wskazany razem z dokumentem znika; wskazany wcześniej w Dokumentach zostaje. */
    private void releaseIssue(TransferNote note, UUID userId) {
        targets.findActive(note.getDocumentId()).filter(target -> !target.getCreatedAt().isBefore(note.getEnteredAt()))
                .ifPresent(target -> transfers.cancel(note.getStoreId(), DocumentType.MM.name(), note.getDocumentId(),
                        userId));
    }

    // --- przyjęcie bez liczenia ---

    /** Przyjęcia z raportu, którymi ta MM mogła już wejść do Mercalys: najpierw zgodne. */
    public List<TransferManual.ReceiptDocument> candidates(UUID storeId, UUID noteId, UUID documentId) {
        return transaction.execute(status -> {
            TransferLedger.Movement movement = waiting(storeId, noteId, documentId);
            Map<String, BigDecimal> wanted = new HashMap<>();
            movement.items().stream().filter(item -> item.issued().signum() > 0).forEach(item -> {
                String ean = TransferArticles.key(item.ean());
                wanted.merge(ean.isEmpty() ? "itm8:" + item.itm8() : ean, item.issued().stripTrailingZeros(),
                        BigDecimal::add);
            });
            return free(storeId, movement).stream().map(document -> {
                Map<String, BigDecimal> found = TransferDocuments.byEan(document, true);
                return new TransferManual.ReceiptDocument(document.getId(), document.getNumber(),
                        document.getDocumentDate().toLocalDate(), found.size(),
                        (int) found.keySet().stream().filter(wanted::containsKey).count(), equal(found, wanted));
            }).sorted(Comparator.comparing(TransferManual.ReceiptDocument::same)
                    .thenComparing(TransferManual.ReceiptDocument::common)
                    .thenComparing(TransferManual.ReceiptDocument::date).reversed()).limit(CANDIDATES).toList();
        });
    }

    private static boolean equal(Map<String, BigDecimal> found, Map<String, BigDecimal> wanted) {
        return found.keySet().equals(wanted.keySet()) && found.entrySet().stream()
                .allMatch(entry -> TransferQuantities.same(entry.getValue(), wanted.get(entry.getKey())));
    }

    private List<Document> free(UUID storeId, TransferLedger.Movement movement) {
        LocalDate recent = LocalDate.now(StoreTime.ZONE).minusDays(TransferDocuments.SEARCH_DAYS);
        LocalDate day = movement.summary().date();
        if (movement.target() != null) {
            LocalDate issued = movement.target().getDocument().getDocumentDate().toLocalDate();
            day = issued.isBefore(day) ? issued : day;
        }
        // Przyjęcie bywa wprowadzone dzień przed wydaniem.
        day = day.minusDays(1);
        return documents.receipts(storeId, day.isBefore(recent) ? day : recent);
    }

    private TransferLedger.Movement waiting(UUID storeId, UUID noteId, UUID documentId) {
        TransferLedger.Movement movement = ledger.find(storeId, noteId, documentId, null);
        TransferMovement summary = movement.summary();
        if (!storeId.equals(summary.toStoreId())) {
            throw ApiException.conflict("Tę MM przyjmuje sklep " + summary.toStore());
        }
        if (summary.status() != TransferMovement.Status.WAITING) {
            throw ApiException.conflict("Ta MM nie czeka już na przyjęcie. Odśwież listę");
        }
        return movement;
    }

    static void requireListed(TransferMovement movement) {
        if (movement.dismissal() != null) {
            throw ApiException.conflict("Ta MM jest usunięta z listy (" + movement.dismissal().by()
                    + "). Najpierw ją przywróć");
        }
    }

    /**
     * „Usuń z listy” i przywrócenie: czekająca MM, której ten sklep nie musi już liczyć. W Mercalys i w sklepie
     * wydającym nic się nie zmienia, a wydający widzi, kto ją usunął.
     */
    public TransferMovement dismiss(UUID storeId, UUID noteId, UUID documentId, boolean value, UUID userId) {
        TransferMovement result = transaction.execute(status -> {
            TransferMovement seen = ledger.find(storeId, noteId, documentId, null).summary();
            service.lockAll(seen.fromStoreId(), seen.toStoreId());
            TransferMovement movement = waiting(storeId, noteId, documentId).summary();
            if ((movement.dismissal() != null) == value) {
                return movement;
            }
            AppUser user = users.getReferenceById(userId);
            if (value) {
                dismissals.saveAndFlush(new TransferDismissal(movement.noteId(), movement.noteId() == null
                        ? movement.documentId() : null, user));
            } else {
                dismissals.findActive(Stream.of(movement.noteId()).filter(Objects::nonNull).toList(),
                        Stream.of(movement.documentId()).filter(Objects::nonNull).toList())
                        .forEach(one -> one.remove(user));
                dismissals.flush();
            }
            return ledger.find(storeId, noteId, documentId, null).summary();
        });
        notices.changed(result.fromStoreId(), result.toStoreId());
        return result;
    }

    /**
     * MM, która jest już w Mercalys, bez liczenia i bez makra: ilości przyjęte są z wybranego dokumentu. Zaległą można
     * zamknąć bez dokumentu, z opisem; wtedy przyjęte jest to, co wydano.
     */
    public TransferMovement confirm(UUID storeId, TransferNoteRequests.Confirm request, UUID userId) {
        UUID id = transaction.execute(status -> {
            TransferMovement seen = waiting(storeId, request.noteId(), request.documentId()).summary();
            service.lockAll(seen.fromStoreId(), seen.toStoreId());
            TransferLedger.Movement movement = waiting(storeId, request.noteId(), request.documentId());
            TransferMovement summary = movement.summary();
            requireListed(summary);
            String description = request.description() == null || request.description().isBlank() ? null
                    : request.description().strip();
            Document document = null;
            if (request.receiptDocumentId() != null) {
                document = free(storeId, movement).stream()
                        .filter(one -> one.getId().equals(request.receiptDocumentId())).findFirst()
                        .orElseThrow(() -> ApiException.conflict("Ten dokument należy już do innej MM. Odśwież listę"));
            } else if (!summary.legacy()) {
                throw ApiException.conflict("Bez dokumentu przyjęcia z Mercalys tę MM trzeba najpierw przeliczyć");
            } else if (description == null) {
                throw ApiException.badRequest("Napisz, skąd wiadomo, że ta MM jest już przyjęta");
            }
            AppUser user = users.getReferenceById(userId);
            TransferNote note = TransferNote.confirmation(storeId, description, user);
            note.target(summary.fromStoreId(), summary.fromStore());
            note.source(summary.noteId(), summary.noteId() == null ? summary.documentId() : null, summary.number());
            if (document != null) {
                note.choose(document.getId(), document.getNumber(), user);
            }
            UUID saved = notes.saveAndFlush(note).getId();
            List<TransferNoteLine> found = lines(storeId, movement, document);
            found.forEach(line -> line.note(saved));
            lines.saveAllAndFlush(found);
            return saved;
        });
        receipts.settle(id, true, false);
        notices.changed(storeId);
        return transaction.execute(status -> ledger.find(storeId, request.noteId(), request.documentId(), null)
                .summary());
    }

    /** Przyjęcie zrobione prosto w Mercalys, do którego osoba wskazała sklep: czeka na jego wydanie. */
    UUID receiptOnly(UUID storeId, Document document, Store from, UUID userId) {
        AppUser user = users.getReferenceById(userId);
        TransferNote note = TransferNote.confirmation(storeId, null, user);
        note.target(from.getId(), TransferLedger.label(from));
        note.choose(document.getId(), document.getNumber(), user);
        UUID saved = notes.saveAndFlush(note).getId();
        List<TransferNoteLine> found = lines(storeId, new TransferLedger.Movement(null, null, List.of(), null), document);
        found.forEach(line -> line.note(saved));
        lines.saveAllAndFlush(found);
        return saved;
    }

    private List<TransferNoteLine> lines(UUID storeId, TransferLedger.Movement movement, Document document) {
        List<TransferLedger.Item> items = movement.items().stream().filter(item -> item.issued().signum() > 0).toList();
        Map<String, TransferOwnArticles.Match> matched = own.match(storeId, items);
        // W raporcie przyjęcie ma ilości na minusie.
        Map<String, BigDecimal> received = new LinkedHashMap<>();
        Map<String, DocumentLine> named = new HashMap<>();
        Map<String, String> byEan = new HashMap<>();
        if (document != null) {
            TransferDocuments.quantities(document).forEach((itm8, quantity) -> received.put(itm8, quantity.negate()));
            for (DocumentLine line : document.getLines()) {
                named.putIfAbsent(line.getItm8(), line);
                String ean = TransferArticles.key(line.getEan());
                if (!ean.isEmpty()) {
                    byEan.putIfAbsent(ean, line.getItm8());
                }
            }
        }
        Map<String, Product> known = new HashMap<>();
        matched.values().stream().map(TransferOwnArticles.Match::product).filter(Objects::nonNull)
                .forEach(product -> known.put(product.getItm8(), product));
        products.findByStoreIdAndItm8In(storeId, Set.copyOf(received.keySet()))
                .forEach(product -> known.put(product.getItm8(), product));
        Map<String, TransferArticles.Article> priced = articles.withPrices(storeId, known.values());
        List<TransferNoteLine> result = new ArrayList<>();
        for (TransferLedger.Item item : items) {
            Product product = matched.get(item.key()).product();
            String itm8 = product == null ? null : product.getItm8();
            BigDecimal quantity = item.issued();
            if (document != null) {
                if (itm8 == null || !received.containsKey(itm8)) {
                    // Na dokumencie ten sam kod może mieć inne ITM8 niż dziś w kartotece.
                    String coded = byEan.get(TransferArticles.key(item.ean()));
                    if (coded != null && sameGoods(item, named.get(coded))) {
                        itm8 = coded;
                    }
                }
                BigDecimal found = itm8 == null ? null : received.remove(itm8);
                quantity = found == null ? BigDecimal.ZERO : found;
            }
            TransferNoteLine line = new TransferNoteLine(null, result.size() + 1, TransferLineSource.TRANSFER,
                    item.issued(), quantity, item.name(), null);
            line.sourceArticle(item.itm8(), item.ean());
            article(line, itm8, priced, named);
            result.add(line);
        }
        received.forEach((itm8, quantity) -> {
            TransferNoteLine line = new TransferNoteLine(null, result.size() + 1, TransferLineSource.ADDED,
                    BigDecimal.ZERO, quantity, null, null);
            article(line, itm8, priced, named);
            result.add(line);
        });
        return result;
    }

    /** Kod wagi i sklepu (od 2) jest w drugim sklepie innym towarem, więc bez tej samej nazwy niczego nie dowodzi. */
    private static boolean sameGoods(TransferLedger.Item item, DocumentLine line) {
        return PairEan.of(item.ean()) != null || NameSimilarity.same(item.name(), line.getName());
    }

    /**
     * Artykuł z kartoteki sklepu, a gdy go w niej nie ma, dane z dokumentu. Nieznany zostaje bez artykułu: ITM8 z MM
     * drugiego sklepu może tu być innym towarem.
     */
    private void article(TransferNoteLine line, String itm8, Map<String, TransferArticles.Article> priced,
            Map<String, DocumentLine> named) {
        if (itm8 != null && priced.containsKey(itm8)) {
            service.set(line, priced.get(itm8));
        } else if (itm8 != null && named.containsKey(itm8)) {
            DocumentLine found = named.get(itm8);
            line.article(itm8, found.getEan(), found.getName(), found.getBrand(), found.getUnit(), null, null);
        }
    }
}
