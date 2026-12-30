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
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.document.entity.DocumentTransferTarget;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.repository.DocumentTransferTargetRepository;
import com.intermanage.backend.document.service.DocumentTransferService;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.transfernote.component.TransferArticles;
import com.intermanage.backend.transfernote.component.TransferDocuments;
import com.intermanage.backend.transfernote.component.TransferGoods;
import com.intermanage.backend.transfernote.component.TransferLedger;
import com.intermanage.backend.transfernote.component.TransferNotices;
import com.intermanage.backend.transfernote.component.TransferOwnArticles;
import com.intermanage.backend.transfernote.dto.TransferManual;
import com.intermanage.backend.transfernote.dto.TransferMovement;
import com.intermanage.backend.transfernote.dto.TransferMovement.Status;
import com.intermanage.backend.transfernote.dto.TransferNoteRequests;
import com.intermanage.backend.transfernote.dto.TransferNoteResponse;
import com.intermanage.backend.transfernote.entity.TransferLineSource;
import com.intermanage.backend.transfernote.entity.TransferNote;
import com.intermanage.backend.transfernote.entity.TransferNoteKind;
import com.intermanage.backend.transfernote.entity.TransferNoteLine;
import com.intermanage.backend.transfernote.mapper.TransferNoteMapper;
import com.intermanage.backend.transfernote.repository.TransferNoteLineRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteRepository;

import tools.jackson.databind.json.JsonMapper;

/**
 * Przyjęcie bez wydania musi dostać parę albo korektę: „To ta MM” łączy je z wydaniem drugiego sklepu, „Utwórz MM” robi
 * brakujące wydanie, a „Skoryguj przyjęcie” zdejmuje towar ze stanu. Samo połączenie niczego nie wprowadza do Mercalys.
 */
@Service
public class TransferPairService {

    private static final Logger log = LoggerFactory.getLogger(TransferPairService.class);
    private static final int CANDIDATES = 30;

    private final TransferNoteService service;
    private final TransferManualService manual;
    private final TransferUnassignedService unassigned;
    private final TransferReceiptService receipts;
    private final TransferLedger ledger;
    private final TransferDocuments documents;
    private final TransferOwnArticles own;
    private final TransferArticles articles;
    private final TransferNoteRepository notes;
    private final TransferNoteLineRepository lines;
    private final DocumentTransferTargetRepository targets;
    private final DocumentTransferService transfers;
    private final AppUserRepository users;
    private final TransferNotices notices;
    private final TransferNoteMapper mapper;
    private final JsonMapper json;
    private final TransactionTemplate transaction;

    public TransferPairService(TransferNoteService service, TransferManualService manual,
            TransferUnassignedService unassigned, TransferReceiptService receipts, TransferLedger ledger,
            TransferDocuments documents, TransferOwnArticles own, TransferArticles articles,
            TransferNoteRepository notes, TransferNoteLineRepository lines, DocumentTransferTargetRepository targets,
            DocumentTransferService transfers, AppUserRepository users, TransferNotices notices,
            TransferNoteMapper mapper, JsonMapper json, TransactionTemplate transaction) {
        this.service = service;
        this.manual = manual;
        this.unassigned = unassigned;
        this.receipts = receipts;
        this.ledger = ledger;
        this.documents = documents;
        this.own = own;
        this.articles = articles;
        this.notes = notes;
        this.lines = lines;
        this.targets = targets;
        this.transfers = transfers;
        this.users = users;
        this.notices = notices;
        this.mapper = mapper;
        this.json = json;
        this.transaction = transaction;
    }

    // --- podpowiedzi ---

    /** Wydania do przyjęcia {@code receiptId} albo przyjęcia bez wydania do podanej MM; najpierw z tym samym towarem. */
    public List<TransferManual.Pair> candidates(UUID storeId, UUID noteId, UUID documentId, UUID receiptId) {
        return transaction.execute(status -> {
            TransferLedger.Movement movement = ledger.find(storeId, noteId, documentId, receiptId);
            TransferMovement summary = movement.summary();
            List<TransferManual.Pair> found = receiptId != null
                    ? summary.status() != Status.UNISSUED ? List.of() : issues(movement)
                    : linkable(summary) ? receiptsFor(movement) : List.of();
            return found.stream().filter(pair -> pair.common() > 0)
                    .sorted(Comparator.comparing(TransferManual.Pair::same).thenComparing(TransferManual.Pair::common)
                            .thenComparing(TransferManual.Pair::date).reversed()).limit(CANDIDATES).toList();
        });
    }

    /** MM, której drugi sklep nie wprowadził jeszcze do Mercalys. */
    private static boolean linkable(TransferMovement movement) {
        return movement.receipts().isEmpty()
                && (movement.status() == Status.WAITING || movement.status() == Status.COUNTED);
    }

    private List<TransferManual.Pair> issues(TransferLedger.Movement receipt) {
        TransferMovement summary = receipt.summary();
        Map<String, BigDecimal> wanted = TransferGoods.of(receipt.items(), TransferLedger.Item::received);
        LocalDate from = summary.date().minusDays(TransferDocuments.SEARCH_DAYS);
        List<TransferManual.Pair> result = new ArrayList<>();
        ledger.between(summary.toStoreId(), from, LocalDate.now(StoreTime.ZONE)).stream()
                .filter(movement -> linkable(movement.summary()) && movement.summary().receiptId() == null
                        && summary.fromStoreId().equals(movement.summary().fromStoreId())
                        && summary.toStoreId().equals(movement.summary().toStoreId()))
                .forEach(movement -> result.add(pair(summary.receiptId(), movement.summary().noteId(),
                        movement.summary().noteId() == null ? movement.summary().documentId() : null,
                        movement.summary().number(), movement.summary().date(),
                        TransferGoods.of(movement.items(), TransferLedger.Item::issued), wanted)));
        for (Document document : unassigned.issues(summary.fromStoreId(), from)) {
            result.add(pair(summary.receiptId(), null, document.getId(), document.getNumber(),
                    document.getDocumentDate().toLocalDate(), TransferGoods.of(document, false), wanted));
        }
        return result;
    }

    private List<TransferManual.Pair> receiptsFor(TransferLedger.Movement issue) {
        TransferMovement summary = issue.summary();
        Map<String, BigDecimal> wanted = TransferGoods.of(issue.items(), TransferLedger.Item::issued);
        return ledger.unpaired(summary.toStoreId()).stream()
                .filter(receipt -> summary.fromStoreId().equals(receipt.summary().fromStoreId())
                        && summary.toStoreId().equals(receipt.summary().toStoreId())
                        && receipt.summary().correctionId() == null)
                .map(receipt -> pair(receipt.summary().receiptId(), summary.noteId(),
                        summary.noteId() == null ? summary.documentId() : null, receipt.summary().number(),
                        receipt.summary().date(),
                        TransferGoods.of(receipt.items(), TransferLedger.Item::received), wanted)).toList();
    }

    private static TransferManual.Pair pair(UUID receiptId, UUID noteId, UUID documentId, String number,
            LocalDate date, Map<String, BigDecimal> found, Map<String, BigDecimal> wanted) {
        return new TransferManual.Pair(receiptId, noteId, documentId, number, date, found.size(),
                (int) found.keySet().stream().filter(wanted::containsKey).count(), found.equals(wanted));
    }

    // --- „To ta MM” ---

    /** Łączy przyjęcie z wydaniem. Czekające przeliczenie tej MM odpada, bo towar jest już w Mercalys. */
    public TransferMovement link(UUID storeId, UUID receiptId, UUID noteId, UUID documentId, UUID userId) {
        if ((noteId == null) == (documentId == null)) {
            throw ApiException.badRequest("Wybierz MM drugiego sklepu");
        }
        TransferMovement result = transaction.execute(status -> {
            TransferMovement seen = ledger.find(storeId, null, null, receiptId).summary();
            service.lockAll(seen.fromStoreId(), seen.toStoreId());
            TransferNote receipt = unissued(storeId, receiptId);
            AppUser user = users.getReferenceById(userId);
            manual.requireUncorrected(receipt, user);
            UUID target = null;
            if (documentId != null && targets.findActive(documentId).isEmpty()
                    && notes.findIssuedByDocuments(List.of(documentId)).isEmpty()) {
                if (unassigned.issues(seen.fromStoreId(), LocalDate.EPOCH).stream()
                        .noneMatch(document -> document.getId().equals(documentId))) {
                    throw changed();
                }
                transfers.setTarget(seen.fromStoreId(), DocumentType.MM.name(), documentId, seen.toStoreId(), userId);
                target = targets.findActive(documentId).orElseThrow().getId();
            }
            TransferLedger.Movement issue = ledger.find(receipt.getStoreId(), noteId, documentId, null);
            TransferMovement summary = issue.summary();
            if (!linkable(summary) || !seen.fromStoreId().equals(summary.fromStoreId())
                    || !seen.toStoreId().equals(summary.toStoreId())) {
                throw changed();
            }
            if (summary.openReceiptId() != null) {
                service.load(receipt.getStoreId(), summary.openReceiptId()).cancel(user);
            }
            notes.findDraftsForReceipt(seen.fromStoreId(), receiptId).forEach(draft -> draft.cancel(user));
            knowArticles(receipt, issue);
            receipt.link(summary.noteId(), summary.noteId() == null ? summary.documentId() : null, summary.number(),
                    target, user);
            notes.flush();
            return ledger.find(storeId, summary.noteId(), summary.noteId() == null ? summary.documentId() : null, null)
                    .summary();
        });
        receipts.settle(receiptId, true, true);
        notices.changed(result.fromStoreId(), result.toStoreId());
        return result;
    }

    private static ApiException changed() {
        return ApiException.conflict("Ta MM ma już swoje przyjęcie albo została wycofana. Odśwież listę");
    }

    private TransferNote unissued(UUID storeId, UUID receiptId) {
        TransferMovement summary = ledger.find(storeId, null, null, receiptId).summary();
        if (summary.status() != Status.UNISSUED) {
            throw ApiException.conflict("To przyjęcie jest już skorygowane");
        }
        return service.load(summary.toStoreId(), receiptId);
    }

    /** Linie przyjęcia dostają artykuły z MM drugiego sklepu; towar spoza niej zostaje nadwyżką. */
    private void knowArticles(TransferNote receipt, TransferLedger.Movement issue) {
        List<TransferLedger.Item> items = issue.items().stream().filter(item -> item.issued().signum() > 0).toList();
        Map<String, TransferLedger.Item> byGoods = new HashMap<>();
        items.forEach(item -> byGoods.putIfAbsent(TransferGoods.key(item.ean(), item.name()), item));
        Map<String, TransferLedger.Item> byOwn = new HashMap<>();
        Map<String, TransferOwnArticles.Match> matched = own.match(receipt.getStoreId(), items);
        items.forEach(item -> {
            Product product = matched.get(item.key()).product();
            if (product != null) {
                byOwn.putIfAbsent(product.getItm8(), item);
            }
        });
        for (TransferNoteLine line : lines.findByNoteIdOrderByPosition(receipt.getId())) {
            TransferLedger.Item item = line.getItm8() == null ? null : byOwn.get(line.getItm8());
            if (item == null) {
                item = byGoods.get(TransferGoods.key(line.getEan(), line.getName()));
            }
            line.sourceArticle(item == null ? null : item.itm8(), item == null ? null : item.ean());
        }
        lines.flush();
    }

    /** Cofnięcie „To ta MM”, dopóki nikt niczego na tej podstawie nie poprawił. */
    public TransferMovement unlink(UUID storeId, UUID receiptId, UUID userId) {
        TransferMovement result = transaction.execute(status -> {
            TransferNote seen = linked(storeId, receiptId);
            service.lockAll(seen.getStoreId(), seen.getTargetStoreId());
            TransferNote receipt = linked(storeId, receiptId);
            manual.requireUntouched(receipt);
            manual.releaseTarget(receipt, userId);
            UUID documentId = receipt.getSourceDocumentId();
            if (documentId != null && targets.findActive(documentId).map(DocumentTransferTarget::getId)
                    .filter(id -> id.equals(receipt.getLinkedTargetId())).isPresent()) {
                transfers.cancel(receipt.getTargetStoreId(), DocumentType.MM.name(), documentId, userId);
            }
            receipt.unlink();
            lines.findByNoteIdOrderByPosition(receiptId).forEach(line -> line.sourceArticle(null, null));
            notes.flush();
            return ledger.find(storeId, null, null, receiptId).summary();
        });
        notices.changed(result.fromStoreId(), result.toStoreId());
        return result;
    }

    private TransferNote linked(UUID storeId, UUID receiptId) {
        return notes.findById(receiptId).filter(note -> note.getLinkedAt() != null && note.getCancelledAt() == null
                && (storeId.equals(note.getStoreId()) || storeId.equals(note.getTargetStoreId())))
                .orElseThrow(() -> ApiException.conflict("To przyjęcie nie jest połączone z MM. Odśwież stronę"));
    }

    // --- „Przyjmij MM”, gdy towar jest już w Mercalys ---

    /**
     * Zatwierdzenie szkicu. Przyjęcie z tym samym towarem, które czeka na parę, zatrzymuje je pytaniem, bo makro
     * wprowadziłoby towar drugi raz; „To ta sama” łączy je zamiast wprowadzać.
     */
    public TransferNoteResponse approve(UUID storeId, UUID id, TransferNoteRequests.Approve request,
            TransferNoteService.Actor actor) {
        record Twin(TransferNote receipt, UUID noteId, UUID documentId) {
        }
        List<Twin> twins = Boolean.TRUE.equals(request.separate()) ? List.of() : transaction.execute(status -> {
            TransferNote note = service.load(storeId, id);
            if (note.getKind() != TransferNoteKind.RECEIPT || note.isRecount() || note.getApprovedAt() != null
                    || note.getCancelledAt() != null) {
                return List.<Twin>of();
            }
            Map<String, BigDecimal> wanted = documents.quantities(note);
            return wanted.isEmpty() ? List.<Twin>of() : ledger.unpaired(storeId).stream()
                    .filter(movement -> storeId.equals(movement.summary().toStoreId())
                            && movement.summary().correctionId() == null
                            && Objects.equals(note.getTargetStoreId(), movement.summary().fromStoreId())
                            && documents.quantities(movement.note()).equals(wanted))
                    .map(movement -> new Twin(movement.note(), note.getSourceNoteId(), note.getSourceDocumentId()))
                    .toList();
        });
        if (twins.isEmpty()) {
            return service.approve(storeId, id, request, actor);
        }
        Twin chosen = twins.stream().filter(twin -> twin.receipt().getId().equals(request.documentId())).findFirst()
                .orElse(null);
        if (chosen == null) {
            throw ApiException.conflict("Ten towar jest już przyjęty w Mercalys")
                    .withProperty("existing", twins.stream().map(twin -> new TransferNoteService.Existing(
                            twin.receipt().getId(), TransferLedger.number(twin.receipt()),
                            TransferLedger.approvedDay(twin.receipt()))).toList());
        }
        link(storeId, chosen.receipt().getId(), chosen.noteId(), chosen.documentId(), actor.userId());
        return service.get(storeId, chosen.receipt().getId());
    }

    // --- brakujące wydanie ---

    /** „Utwórz MM do tego przyjęcia”: szkic wydania z przyjętym towarem. Drugie kliknięcie otwiera ten sam. */
    public TransferNoteResponse issue(UUID storeId, UUID receiptId, UUID userId) {
        UUID id = transaction.execute(status -> {
            service.lock(storeId);
            TransferLedger.Movement movement = ledger.find(storeId, null, null, receiptId);
            TransferMovement summary = movement.summary();
            if (!storeId.equals(summary.fromStoreId())) {
                throw ApiException.conflict("Wydanie robi sklep, który wysłał towar: " + summary.fromStore());
            }
            requireOpen(summary);
            UUID started = notes.findDraftsForReceipt(storeId, receiptId).stream().map(TransferNote::getId).findFirst()
                    .orElse(null);
            if (started != null) {
                return started;
            }
            TransferNote note = new TransferNote(storeId, users.getReferenceById(userId));
            note.target(summary.toStoreId(), summary.toStore());
            note.forReceipt(receiptId);
            UUID saved = notes.saveAndFlush(note).getId();
            List<TransferLedger.Item> items = movement.items();
            Map<String, TransferOwnArticles.Match> matched = own.match(storeId, items);
            Map<String, TransferArticles.Article> priced = articles.withPrices(storeId, matched.values().stream()
                    .map(TransferOwnArticles.Match::product).filter(Objects::nonNull).toList());
            int position = 0;
            for (TransferLedger.Item item : items) {
                TransferNoteLine line = new TransferNoteLine(saved, ++position, TransferLineSource.ADDED, null,
                        item.received(), item.name(), null);
                TransferOwnArticles.Match match = matched.get(item.key());
                if (match.product() != null) {
                    service.set(line, priced.get(match.product().getItm8()));
                } else {
                    line.candidates(json.writeValueAsString(match.candidates().stream().map(mapper::toCandidate)
                            .toList()));
                }
                lines.save(line);
            }
            lines.flush();
            return saved;
        });
        notices.changed(storeId);
        return service.get(storeId, id);
    }

    private static void requireOpen(TransferMovement summary) {
        if (summary.status() != Status.UNISSUED) {
            throw ApiException.conflict("To przyjęcie jest już skorygowane");
        }
        if (summary.correctionId() != null) {
            throw ApiException.conflict("Korekta tego przyjęcia jest już w kolejce na komputerze sklepu");
        }
    }

    /** Wydanie zrobione do przyjęcia od razu ma w nim parę, więc nikt nie liczy towaru drugi raz. */
    @EventListener
    public void afterIssued(TransferNoteService.IssuedForReceipt event) {
        try {
            link(event.storeId(), event.receiptId(), event.noteId(), null, event.userId());
        } catch (RuntimeException e) {
            log.warn("MM {} bez połączenia z przyjęciem {}", event.noteId(), event.receiptId(), e);
        }
    }

    // --- korekta ---

    /** „Skoryguj przyjęcie”: szkic, który zdejmuje cały przyjęty towar ze stanu. Drugie kliknięcie otwiera ten sam. */
    public TransferNoteResponse correct(UUID storeId, UUID receiptId, UUID userId) {
        UUID id = transaction.execute(status -> {
            service.lock(storeId);
            TransferLedger.Movement movement = ledger.find(storeId, null, null, receiptId);
            TransferMovement summary = movement.summary();
            if (!storeId.equals(summary.toStoreId())) {
                throw ApiException.conflict("Przyjęcie koryguje sklep, który je zrobił: " + summary.toStore());
            }
            requireOpen(summary);
            UUID started = notes.findUnconfirmedReversals(List.of(receiptId), List.of()).stream()
                    .filter(draft -> draft.getApprovedAt() == null).map(TransferNote::getId).findFirst().orElse(null);
            if (started != null) {
                return started;
            }
            TransferNote note = TransferNote.reversal(storeId, receiptId, null, summary.number(),
                    users.getReferenceById(userId));
            note.target(summary.fromStoreId(), summary.fromStore());
            UUID saved = notes.saveAndFlush(note).getId();
            Map<String, TransferNoteLine> prices = lines.findByNoteIdOrderByPosition(receiptId).stream()
                    .filter(line -> line.getItm8() != null)
                    .collect(Collectors.toMap(TransferNoteLine::getItm8, line -> line, (a, b) -> a));
            Map<String, TransferLedger.Item> items = new LinkedHashMap<>();
            Map<String, BigDecimal> quantities = new LinkedHashMap<>();
            for (TransferLedger.Item item : movement.items()) {
                if (item.itm8() == null || TransferArticles.key(item.ean()).isEmpty()) {
                    throw ApiException.conflict("Artykuł " + item.name() + " nie ma EAN-u, skoryguj przyjęcie w Mercalys");
                }
                items.putIfAbsent(item.itm8(), item);
                quantities.merge(item.itm8(), item.received(), BigDecimal::add);
            }
            int position = 0;
            for (TransferLedger.Item item : items.values()) {
                BigDecimal quantity = quantities.get(item.itm8());
                TransferNoteLine line = new TransferNoteLine(saved, ++position, TransferLineSource.CORRECTION, quantity,
                        quantity, null, null);
                TransferNoteLine price = prices.get(item.itm8());
                line.article(item.itm8(), item.ean(), item.name(), item.brand(), item.unit(),
                        price == null ? null : price.getUnitNet(), price == null ? null : price.getVatPercent());
                lines.save(line);
            }
            lines.flush();
            return saved;
        });
        notices.changed(storeId);
        return service.get(storeId, id);
    }
}
