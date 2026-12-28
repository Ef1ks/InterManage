package com.intermanage.backend.transfernote.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.auth.entity.PermissionCategory;
import com.intermanage.backend.auth.entity.PermissionLevel;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.repository.UserStoreRoleRepository;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.entity.DocumentTransferTarget;
import com.intermanage.backend.document.repository.DocumentTransferTargetRepository;
import com.intermanage.backend.document.service.DocumentTransferService;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.product.service.ProductCodeLinkService;
import com.intermanage.backend.push.service.PushService;
import com.intermanage.backend.transfernote.component.TransferArticles;
import com.intermanage.backend.transfernote.component.TransferLedger;
import com.intermanage.backend.transfernote.component.TransferNoteStates;
import com.intermanage.backend.transfernote.dto.IncomingTransferNotes;
import com.intermanage.backend.transfernote.dto.TransferMovement;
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
 * Przyjęcie MM z innego sklepu: lista czekających, „Przyjmij MM” (szkic z ilościami z wydania i własnymi artykułami),
 * łączenie przyjęcia z asystenta z czekającą MM oraz powiadomienia o różnicach.
 */
@Service
public class TransferReceiptService {

    private static final Logger log = LoggerFactory.getLogger(TransferReceiptService.class);
    /** Tyle dni wstecz pokazujemy przyjęte MM. */
    private static final int RECENT_DAYS = 30;
    private static final String LIVE_DIFFERENCE = "difference";

    private final TransferNoteService service;
    private final TransferLedger ledger;
    private final TransferNoteStates states;
    private final TransferNoteRepository notes;
    private final TransferNoteLineRepository lines;
    private final TransferArticles articles;
    private final ProductCodeLinkService codes;
    private final ProductRepository products;
    private final DocumentTransferTargetRepository targets;
    private final DocumentTransferService transfers;
    private final AppUserRepository users;
    private final UserStoreRoleRepository storeRoles;
    private final PushService push;
    private final TransferNoteMapper mapper;
    private final LiveEvents live;
    private final JsonMapper json;
    private final TransactionTemplate transaction;

    public TransferReceiptService(TransferNoteService service, TransferLedger ledger, TransferNoteStates states,
            TransferNoteRepository notes, TransferNoteLineRepository lines, TransferArticles articles,
            ProductCodeLinkService codes, ProductRepository products, DocumentTransferTargetRepository targets,
            DocumentTransferService transfers, AppUserRepository users, UserStoreRoleRepository storeRoles,
            PushService push, TransferNoteMapper mapper, LiveEvents live, JsonMapper json,
            TransactionTemplate transaction) {
        this.service = service;
        this.ledger = ledger;
        this.states = states;
        this.notes = notes;
        this.lines = lines;
        this.articles = articles;
        this.codes = codes;
        this.products = products;
        this.targets = targets;
        this.transfers = transfers;
        this.users = users;
        this.storeRoles = storeRoles;
        this.push = push;
        this.mapper = mapper;
        this.live = live;
        this.json = json;
        this.transaction = transaction;
    }

    // --- lista ---

    public IncomingTransferNotes incoming(UUID storeId) {
        return transaction.execute(status -> {
            LocalDate today = LocalDate.now(StoreTime.ZONE);
            List<TransferMovement> recent = ledger.between(storeId, today.minusDays(RECENT_DAYS), today).stream()
                    .map(TransferLedger.Movement::summary)
                    .filter(movement -> storeId.equals(movement.toStoreId())).toList();
            return new IncomingTransferNotes(
                    ledger.waiting(storeId).stream().map(TransferLedger.Movement::summary).toList(),
                    recent.stream().filter(movement -> movement.openReceiptId() != null).toList(),
                    recent.stream().filter(movement -> movement.openReceiptId() == null
                            && movement.status() != TransferMovement.Status.WAITING
                            && movement.status() != TransferMovement.Status.UNDERWAY).toList());
        });
    }

    public int waitingCount(UUID storeId) {
        return transaction.execute(status -> ledger.waiting(storeId).size());
    }

    public TransferMovement movement(UUID storeId, UUID noteId, UUID documentId, UUID receiptId) {
        return transaction.execute(status -> ledger.find(storeId, noteId, documentId, receiptId).summary());
    }

    // --- „Przyjmij MM” ---

    /**
     * Szkic przyjęcia z tym, czego sklep z tej MM jeszcze nie przyjął. Towar bez pewnego odpowiednika w kartotece
     * czeka na wybór artykułu albo pominięcie. Drugie kliknięcie otwiera ten sam szkic.
     */
    public TransferNoteResponse open(UUID storeId, UUID noteId, UUID documentId, UUID userId) {
        UUID id = transaction.execute(status -> {
            service.lock(storeId);
            TransferLedger.Movement movement = received(storeId, noteId, documentId);
            List<TransferLedger.Item> left = left(movement);
            if (left.isEmpty()) {
                throw ApiException.conflict(movement.summary().openReceiptId() != null
                        ? "Przyjęcie tej MM jest już w kolejce na komputerze sklepu"
                        : "Ta MM jest już przyjęta");
            }
            UUID known = notes.findReceiptDrafts(storeId, movement.summary().noteId(),
                    movement.summary().documentId()).stream().filter(draft -> matches(draft, left))
                    .map(TransferNote::getId).findFirst().orElse(null);
            if (known != null) {
                return known;
            }
            TransferNote note = TransferNote.receipt(storeId, users.getReferenceById(userId));
            source(note, movement);
            UUID created = notes.saveAndFlush(note).getId();
            Map<String, Match> found = match(storeId, left);
            Map<String, TransferArticles.Article> priced = articles.withPrices(storeId,
                    found.values().stream().map(Match::product).filter(Objects::nonNull).toList());
            int position = 0;
            for (TransferLedger.Item item : left) {
                TransferNoteLine line = new TransferNoteLine(created, ++position, TransferLineSource.TRANSFER,
                        item.left(), item.left(), item.name(), null);
                line.sourceArticle(item.itm8(), item.ean(), item.left());
                Match match = found.get(item.itm8());
                if (match.product() != null) {
                    service.set(line, priced.get(match.product().getItm8()));
                } else {
                    line.candidates(json.writeValueAsString(match.candidates().stream().map(mapper::toCandidate)
                            .toList()));
                }
                lines.save(line);
            }
            lines.flush();
            return created;
        });
        live.publish(storeId, TransferNoteService.TOPIC, Map.of());
        return service.get(storeId, id);
    }

    private TransferLedger.Movement received(UUID storeId, UUID noteId, UUID documentId) {
        TransferLedger.Movement movement = ledger.find(storeId, noteId, documentId, null);
        if (!storeId.equals(movement.summary().toStoreId())) {
            throw ApiException.conflict("Tę MM przyjmuje sklep " + movement.summary().toStore());
        }
        return movement;
    }

    private static List<TransferLedger.Item> left(TransferLedger.Movement movement) {
        return movement.items().stream().filter(item -> item.left().signum() > 0).toList();
    }

    private static void source(TransferNote note, TransferLedger.Movement movement) {
        TransferMovement summary = movement.summary();
        note.target(summary.fromStoreId(), summary.fromStore());
        note.source(summary.noteId(), summary.noteId() == null ? summary.documentId() : null, summary.number());
    }

    /** Szkic otwarty wcześniej jest dobry, gdy ma dokładnie te pozycje, które zostały do przyjęcia. */
    private boolean matches(TransferNote draft, List<TransferLedger.Item> left) {
        Map<String, BigDecimal> expected = new HashMap<>();
        left.forEach(item -> expected.put(item.itm8(), item.left().stripTrailingZeros()));
        Map<String, BigDecimal> present = new HashMap<>();
        lines.findByNoteIdOrderByPosition(draft.getId()).stream().filter(line -> line.getSourceItm8() != null)
                .forEach(line -> present.put(line.getSourceItm8(), line.getOrderedQuantity().stripTrailingZeros()));
        return expected.equals(present);
    }

    private record Match(Product product, List<Product> candidates) {
    }

    /**
     * Własne artykuły dla towarów z MM: oficjalny EAN wskazuje towar na pewno, kody wagi i sklepu (od 2) są w każdym
     * sklepie inne, więc przy nich musi się zgadzać też nazwa. Klucz: ITM8 sklepu wydającego.
     */
    private Map<String, Match> match(UUID storeId, List<TransferLedger.Item> items) {
        Map<String, String> owners = new LinkedHashMap<>();
        for (TransferLedger.Item item : items) {
            if (ProductCodeLinkService.isOfficial(item.ean())) {
                List<ProductCodeLinkService.CodeOwner> found = codes.owners(storeId, item.ean());
                if (found.size() == 1) {
                    owners.put(item.itm8(), found.getFirst().itm8());
                }
            }
        }
        Map<String, Product> known = new HashMap<>();
        if (!owners.isEmpty()) {
            products.findByStoreIdAndItm8In(storeId, new HashSet<>(owners.values()))
                    .forEach(product -> known.put(product.getItm8(), product));
        }
        Map<String, Match> result = new HashMap<>();
        for (TransferLedger.Item item : items) {
            Product own = known.get(owners.get(item.itm8()));
            if (own != null && !TransferArticles.key(own.getEan()).isEmpty()) {
                result.put(item.itm8(), new Match(own, List.of()));
                continue;
            }
            TransferArticles.Match match = articles.match(storeId, item.ean(),
                    item.name() == null || item.name().isBlank() ? List.of() : List.of(item.name()));
            // Sam kod od 2 bez nazwy niczego nie dowodzi.
            boolean certain = match.product() != null && (item.name() != null && !item.name().isBlank()
                    || ProductCodeLinkService.isOfficial(item.ean()));
            result.put(item.itm8(), certain ? new Match(match.product(), List.of())
                    : new Match(null, match.product() != null ? List.of(match.product()) : match.candidates()));
        }
        return result;
    }

    // --- przyjęcie z asystenta ---

    /** Czekająca MM, w której są towary z tego szkicu; {@code common}: ile pozycji szkicu do niej pasuje. */
    public record Suggestion(TransferMovement movement, int common) {
    }

    /** Czekające MM z tymi samymi towarami, najlepiej pasująca pierwsza; ze sklepu ze szkicu, gdy jest wybrany. */
    public List<Suggestion> suggestions(UUID storeId, UUID id) {
        return transaction.execute(status -> {
            TransferNote note = service.load(storeId, id);
            if (note.getKind() != TransferNoteKind.RECEIPT || note.getSourceNoteId() != null
                    || note.getSourceDocumentId() != null) {
                return List.<Suggestion>of();
            }
            List<TransferNoteLine> counted = lines.findByNoteIdOrderByPosition(id).stream()
                    .filter(line -> line.counts() && line.getItm8() != null).toList();
            List<Suggestion> result = new ArrayList<>();
            for (TransferLedger.Movement movement : counted.isEmpty() ? List.<TransferLedger.Movement>of()
                    : ledger.waiting(storeId)) {
                if (note.getTargetStoreId() != null
                        && !note.getTargetStoreId().equals(movement.summary().fromStoreId())) {
                    continue;
                }
                int common = pairs(storeId, counted, left(movement)).size();
                if (common > 0) {
                    result.add(new Suggestion(movement.summary(), common));
                }
            }
            result.sort(Comparator.comparingInt(Suggestion::common).reversed());
            return result;
        });
    }

    /** Pozycje szkicu, które odpowiadają pozycjom MM. */
    private Map<TransferNoteLine, TransferLedger.Item> pairs(UUID storeId, List<TransferNoteLine> found,
            List<TransferLedger.Item> items) {
        Map<String, Match> matched = match(storeId, items);
        Map<TransferNoteLine, TransferLedger.Item> result = new LinkedHashMap<>();
        Set<String> used = new HashSet<>();
        for (TransferNoteLine line : found) {
            items.stream().filter(item -> !used.contains(item.itm8()))
                    .filter(item -> matched.get(item.itm8()).product() != null
                            && matched.get(item.itm8()).product().getItm8().equals(line.getItm8())
                            || !TransferArticles.key(line.getEan()).isEmpty()
                                    && TransferArticles.key(line.getEan()).equals(TransferArticles.key(item.ean())))
                    .findFirst().ifPresent(item -> {
                        used.add(item.itm8());
                        result.put(line, item);
                    });
        }
        return result;
    }

    /**
     * Łączy przyjęcie z listy osoby z czekającą MM. Ilości zostają od osoby; towary z MM, których nie podała, dalej
     * czekają na przyjęcie.
     */
    public TransferNoteResponse link(UUID storeId, UUID id, UUID noteId, UUID documentId) {
        transaction.executeWithoutResult(status -> {
            service.lock(storeId);
            TransferNote note = service.load(storeId, id);
            if (note.getKind() != TransferNoteKind.RECEIPT || note.getApprovedAt() != null) {
                throw ApiException.conflict("Z czekającą MM można połączyć tylko szkic przyjęcia");
            }
            List<TransferNoteLine> found = lines.findByNoteIdOrderByPosition(id);
            TransferLedger.Movement movement = noteId == null && documentId == null ? null
                    : received(storeId, noteId, documentId);
            // Ta sama MM drugi raz (dopisany towar): połączone pozycje zostają, artykuł mogła wskazać osoba.
            if (movement == null || !Objects.equals(note.getSourceNoteId(), movement.summary().noteId())
                    || note.getSourceNoteId() == null
                            && !Objects.equals(note.getSourceDocumentId(), movement.summary().documentId())) {
                found.forEach(line -> line.sourceArticle(null, null, null));
            }
            if (movement == null) {
                note.source(null, null, null);
                return;
            }
            source(note, movement);
            Set<String> used = new HashSet<>();
            found.stream().map(TransferNoteLine::getSourceItm8).filter(Objects::nonNull).forEach(used::add);
            pairs(storeId, found.stream().filter(line -> line.getItm8() != null && line.getSourceItm8() == null)
                    .toList(), left(movement).stream().filter(item -> !used.contains(item.itm8())).toList())
                    .forEach((line, item) -> line.sourceArticle(item.itm8(), item.ean(), item.left()));
        });
        live.publish(storeId, TransferNoteService.TOPIC, Map.of());
        return service.get(storeId, id);
    }

    // --- po makrze i po raporcie ---

    /** MM weszła do Mercalys: drugi sklep od razu ją widzi, a przy różnicy sklepy dostają powiadomienie. */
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

    /**
     * MM zmieniła stan: odświeża drugi sklep, a gdy jest już w Mercalys, uzupełnia Dokumenty i zgłasza różnicę.
     * {@code again}: różnica z raportu dokumentów jest nowa, choć o wcześniejszej już pisaliśmy.
     */
    void settle(UUID id, boolean done, boolean again) {
        UUID other = transaction.execute(status -> notes.findById(id).map(TransferNote::getTargetStoreId).orElse(null));
        if (other == null) {
            return;
        }
        live.publish(other, TransferNoteService.TOPIC, Map.of());
        if (!done) {
            return;
        }
        transaction.executeWithoutResult(status -> {
            TransferNote note = notes.findById(id).orElseThrow();
            if (note.getKind() == TransferNoteKind.ISSUE || !states.done(note)) {
                return;
            }
            boolean receipt = note.getKind() == TransferNoteKind.RECEIPT;
            boolean unissued = receipt && note.getSourceNoteId() == null && note.getSourceDocumentId() == null;
            TransferLedger.Movement movement = unissued ? ledger.find(note.getStoreId(), null, null, id)
                    : note.getSourceNoteId() == null && note.getSourceDocumentId() == null ? null
                            : ledger.find(note.getStoreId(), note.getSourceNoteId(), note.getSourceDocumentId(), null);
            if (movement != null && movement.summary().unresolved()
                    && (again || note.getDifferenceNotifiedAt() == null)) {
                note.differenceNotified();
                // Przy przyjęciu przyjmujący sam wpisał ilości, więc wiedzieć musi wydający. Po poprawce obaj.
                notify(movement, movement.summary().fromStoreId());
                if (!receipt) {
                    notify(movement, movement.summary().toStoreId());
                }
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
            return notes.findReceipts(issueId == null ? List.of() : List.of(issueId), List.of(documentId)).stream()
                    .filter(states::done).limit(1).map(receipt -> new Entry(receipt.getStoreId(), target.getId(),
                            receipt.getDocumentId(), receipt.getApprovedBy().getId(),
                            target.getEnteredAt() != null)).toList();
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

    /** Powiadomienie na telefon i w otwartej aplikacji dla osób, które w tym sklepie mogą robić MM, i autora MM. */
    private void notify(TransferLedger.Movement movement, UUID storeId) {
        TransferMovement summary = movement.summary();
        Set<UUID> recipients = new LinkedHashSet<>();
        storeRoles.findActiveInStore(storeId).stream().filter(assignment -> {
            Map<PermissionCategory, PermissionLevel> granted = assignment.getRole().effectivePermissions();
            return granted.get(PermissionCategory.DOCUMENTS) == PermissionLevel.EDIT
                    || granted.get(PermissionCategory.DATA_ENTRY) == PermissionLevel.EDIT
                    || granted.get(PermissionCategory.DELI_ORDERS) == PermissionLevel.EDIT;
        }).forEach(assignment -> recipients.add(assignment.getUser().getId()));
        if (movement.note() != null && storeId.equals(movement.note().getStoreId())
                && movement.note().getApprovedBy() != null) {
            recipients.add(movement.note().getApprovedBy().getId());
        }
        long wrong = summary.lines().stream().filter(line -> line.difference().signum() != 0).count();
        String title = summary.status() == TransferMovement.Status.UNISSUED ? "Przyjęta MM bez wydania"
                : "Różnica na MM " + summary.number();
        String body = summary.status() == TransferMovement.Status.UNISSUED
                ? summary.toStore() + " przyjął towar od " + summary.fromStore() + ", a nie ma do niego wydanej MM"
                : summary.fromStore() + " → " + summary.toStore() + ": pozycji z inną ilością " + wrong
                        + ". Popraw MM albo oznacz jako wyjaśnione";
        push.notify(recipients, title, body, Map.of("url", "/transfers", "storeId", storeId.toString()));
        live.publish(storeId, TransferNoteService.TOPIC, Map.of("action", LIVE_DIFFERENCE, "title", title, "body", body,
                "id", String.valueOf(summary.noteId() != null ? summary.noteId()
                        : summary.documentId() != null ? summary.documentId() : summary.receiptId())));
    }
}
