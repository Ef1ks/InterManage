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
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.deliorder.entity.DeliOrder;
import com.intermanage.backend.deliorder.repository.DeliOrderRepository;
import com.intermanage.backend.deliorder.service.DeliOrderService;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.document.entity.DocumentTransferTarget;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.repository.DocumentRepository;
import com.intermanage.backend.document.repository.DocumentTransferTargetRepository;
import com.intermanage.backend.document.service.DeliveryCorrectionService;
import com.intermanage.backend.document.service.DocumentService;
import com.intermanage.backend.document.service.DocumentTransferService;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.transfernote.component.TransferArticles;
import com.intermanage.backend.transfernote.component.TransferDocuments;
import com.intermanage.backend.transfernote.component.TransferLedger;
import com.intermanage.backend.transfernote.dto.TransferNoteRequests;
import com.intermanage.backend.transfernote.dto.TransferNoteResponse;
import com.intermanage.backend.transfernote.dto.TransferSource;
import com.intermanage.backend.transfernote.entity.TransferLineSource;
import com.intermanage.backend.transfernote.entity.TransferNote;
import com.intermanage.backend.transfernote.entity.TransferNoteKind;
import com.intermanage.backend.transfernote.entity.TransferNoteLine;
import com.intermanage.backend.transfernote.repository.TransferNoteLineRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteRepository;

/**
 * Wycofanie i poprawa MM: lista MM do wyboru (z aplikacji i z raportu dokumentów), ilości po wcześniejszych poprawkach
 * i szkic ze zmianami. Po imporcie raportu rozpoznaje dokumenty MM z aplikacji i podpina je pod zamówienie.
 */
@Service
public class TransferSourceService {

    private static final Logger log = LoggerFactory.getLogger(TransferSourceService.class);
    /** Tyle dni wstecz można wycofać albo poprawić MM. */
    static final int SOURCE_DAYS = 60;
    /** Tyle dni po utworzeniu MM szukamy jej dokumentu w raporcie. */
    private static final int DOCUMENT_DAYS = 4;

    private final TransferNoteService service;
    private final TransferReceiptService receipts;
    private final TransferLedger ledger;
    private final TransferDocuments own;
    private final TransferNoteRepository notes;
    private final TransferNoteLineRepository lines;
    private final TransferArticles articles;
    private final ProductRepository products;
    private final DocumentRepository documents;
    private final DocumentTransferTargetRepository targets;
    private final DocumentTransferService transfers;
    private final DeliveryCorrectionService corrections;
    private final DeliOrderRepository orders;
    private final DeliOrderService deliOrders;
    private final AppUserRepository users;
    private final LiveEvents live;
    private final TransactionTemplate transaction;

    public TransferSourceService(TransferNoteService service, TransferReceiptService receipts,
            TransferLedger ledger, TransferDocuments own, TransferNoteRepository notes,
            TransferNoteLineRepository lines, TransferArticles articles, ProductRepository products,
            DocumentRepository documents, DocumentTransferTargetRepository targets, DocumentTransferService transfers,
            DeliveryCorrectionService corrections, DeliOrderRepository orders, DeliOrderService deliOrders,
            AppUserRepository users, LiveEvents live,
            TransactionTemplate transaction) {
        this.service = service;
        this.receipts = receipts;
        this.ledger = ledger;
        this.own = own;
        this.notes = notes;
        this.lines = lines;
        this.articles = articles;
        this.products = products;
        this.documents = documents;
        this.targets = targets;
        this.transfers = transfers;
        this.corrections = corrections;
        this.orders = orders;
        this.deliOrders = deliOrders;
        this.users = users;
        this.live = live;
        this.transaction = transaction;
    }

    /** MM z ostatnich 60 dni, od najnowszej: z aplikacji i z raportu dokumentów. */
    public List<TransferSource> list(UUID storeId) {
        return transaction.execute(status -> {
            List<TransferNote> approved = notes.findApproved(storeId, TransferNoteService.daysAgo(SOURCE_DAYS));
            Set<UUID> own = approved.stream().map(TransferNote::getDocumentId).filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            List<TransferNote> issued = approved.stream().filter(note -> note.getKind() == TransferNoteKind.ISSUE
                    && service.status(note).equals("DONE")).toList();
            Map<UUID, Long> counts = lines.findByNoteIdIn(issued.stream().map(TransferNote::getId).toList()).stream()
                    .filter(TransferNoteLine::counts)
                    .collect(Collectors.groupingBy(TransferNoteLine::getNoteId, Collectors.counting()));
            List<TransferSource> result = new ArrayList<>();
            issued.forEach(note -> result.add(source(note, counts.getOrDefault(note.getId(), 0L).intValue(),
                    List.of())));
            LocalDate today = LocalDate.now(StoreTime.ZONE);
            List<Document> found = documents.findDatedWithLines(storeId, DocumentType.MM,
                            today.minusDays(SOURCE_DAYS).atStartOfDay(), today.plusDays(1).atStartOfDay()).stream()
                    .filter(document -> document.isCorrectable() && !own.contains(document.getId())).toList();
            Map<UUID, String> names = targetNames(found);
            found.forEach(document -> result.add(source(document, names.get(document.getId()), List.of())));
            result.sort(Comparator.comparing(TransferSource::date, Comparator.reverseOrder())
                    .thenComparing(TransferSource::number, Comparator.reverseOrder()));
            return result;
        });
    }

    private Map<UUID, String> targetNames(List<Document> found) {
        return found.isEmpty() ? Map.of()
                : targets.findActive(found.stream().map(Document::getId).toList()).stream()
                        .collect(Collectors.toMap(target -> target.getDocument().getId(),
                                target -> TransferNoteService.label(target.getTargetStore()), (a, b) -> a));
    }

    private static TransferSource source(TransferNote note, int count, List<TransferSource.Line> found) {
        return new TransferSource(note.getId(), note.getDocumentId(), TransferNoteService.number(note),
                TransferNoteService.approvedDay(note), note.getTargetName(), count, found);
    }

    private static TransferSource source(Document document, String target, List<TransferSource.Line> found) {
        return new TransferSource(null, document.getId(), document.getNumber(),
                document.getDocumentDate().toLocalDate(), target, document.getLineCount(), found);
    }

    /** MM z ilościami, które na niej teraz są (po wcześniejszych wycofaniach i poprawkach). */
    public TransferSource details(UUID storeId, UUID noteId, UUID documentId) {
        return transaction.execute(status -> {
            if (noteId != null) {
                TransferNote note = service.load(storeId, noteId);
                if (note.getKind() != TransferNoteKind.ISSUE || !service.status(note).equals("DONE")) {
                    throw ApiException.conflict("Wycofać można tylko MM, która jest już w Mercalys");
                }
                List<TransferSource.Line> found = ledger.issued(note, false);
                return source(note, found.size(), found);
            }
            if (documentId == null) {
                throw ApiException.notFound("Nie ma takiej MM");
            }
            Document document = document(storeId, documentId);
            if (!document.isCorrectable()) {
                throw ApiException.conflict("To nie jest MM wydana do innego sklepu");
            }
            List<TransferSource.Line> found = ledger.issued(storeId, document, null, false);
            return source(document, targetNames(List.of(document)).get(documentId), found);
        });
    }

    private Document document(UUID storeId, UUID id) {
        return documents.findWithLines(storeId, DocumentType.MM, id)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiej MM"));
    }

    /** Szkic wycofania albo poprawy: zmiana ilości każdego artykułu, który ma mieć inną ilość niż teraz. */
    public TransferNoteResponse correct(UUID storeId, TransferNoteRequests.Correct request,
            AppUserPrincipal principal) {
        UUID id = transaction.execute(status -> {
            TransferSource source = details(storeId, request.noteId(), request.documentId());
            Map<String, TransferSource.Line> current = source.lines().stream()
                    .collect(Collectors.toMap(TransferSource.Line::itm8, line -> line));
            Map<String, BigDecimal> wanted = new LinkedHashMap<>();
            for (TransferNoteRequests.Correct.Line line : request.lines()) {
                if (!current.containsKey(line.itm8()) || wanted.put(line.itm8(), line.quantity()) != null) {
                    throw ApiException.conflict("MM zmieniła się w międzyczasie. Wybierz ją jeszcze raz");
                }
                if (line.quantity().signum() < 0) {
                    throw ApiException.badRequest("Ilość na MM nie może być ujemna");
                }
            }
            wanted.entrySet().removeIf(entry -> entry.getValue()
                    .compareTo(current.get(entry.getKey()).quantity()) == 0);
            if (wanted.isEmpty()) {
                throw ApiException.badRequest("Nic się nie zmienia: wybierz pozycje do wycofania albo zmień ilość");
            }
            service.requireCorrectable(storeId, source.noteId(), source.documentId(), wanted.entrySet().stream()
                    .collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue()
                            .subtract(current.get(entry.getKey()).quantity()))));
            UUID started = started(storeId, source, wanted, current);
            if (started != null) {
                return started;
            }
            TransferNote note = TransferNote.reversal(storeId, source.noteId(), source.documentId(), source.number(),
                    users.getReferenceById(principal.getId()));
            UUID target = source.noteId() != null ? service.load(storeId, source.noteId()).getTargetStoreId()
                    : targets.findActive(source.documentId()).map(DocumentTransferTarget::getTargetStore)
                            .map(store -> store.getId()).orElse(null);
            note.target(target, source.targetName());
            UUID noteId = notes.saveAndFlush(note).getId();
            Map<String, TransferArticles.Article> known = articles.withPrices(storeId,
                    products.findByStoreIdAndItm8In(storeId, wanted.keySet()));
            int position = 0;
            for (Map.Entry<String, BigDecimal> entry : wanted.entrySet()) {
                TransferSource.Line line = current.get(entry.getKey());
                TransferNoteLine added = new TransferNoteLine(noteId, ++position, TransferLineSource.CORRECTION,
                        line.quantity(), entry.getValue().subtract(line.quantity()), null, null);
                TransferArticles.Article article = known.get(entry.getKey());
                Product product = article == null ? null : article.product();
                // Kod z pierwotnej MM: artykuł mógł od tego czasu dostać inny kod główny.
                String ean = line.ean() != null && !line.ean().isBlank() ? line.ean()
                        : product == null ? null : product.getEan();
                if (ean == null || ean.isBlank()) {
                    throw ApiException.conflict("Artykuł " + line.name() + " nie ma EAN-u, wycofaj go w Mercalys");
                }
                added.article(line.itm8(), ean, line.name(), line.brand(),
                        article == null ? line.unit() : article.unit(),
                        article == null ? null : article.unitNet(), article == null ? null : article.vatPercent());
                lines.save(added);
            }
            return noteId;
        });
        live.publish(storeId, TransferNoteService.TOPIC, Map.of());
        return service.get(storeId, id);
    }

    /** Zaczęty szkic z tymi samymi zmianami: drugie „Wycofaj” otwiera go, zamiast zakładać kolejny. */
    private UUID started(UUID storeId, TransferSource source, Map<String, BigDecimal> wanted,
            Map<String, TransferSource.Line> current) {
        Map<String, List<BigDecimal>> changes = new HashMap<>();
        wanted.forEach((itm8, quantity) -> {
            BigDecimal before = current.get(itm8).quantity();
            changes.put(itm8, List.of(before.stripTrailingZeros(), quantity.subtract(before).stripTrailingZeros()));
        });
        List<UUID> none = List.of();
        return notes.findUnconfirmedReversals(source.noteId() == null ? none : List.of(source.noteId()),
                source.documentId() == null ? none : List.of(source.documentId())).stream()
                .filter(draft -> draft.getStoreId().equals(storeId) && draft.getApprovedAt() == null)
                .filter(draft -> {
                    Map<String, List<BigDecimal>> present = new HashMap<>();
                    for (TransferNoteLine line : lines.findByNoteIdOrderByPosition(draft.getId())) {
                        if (line.getRemovedAt() != null) {
                            continue;
                        }
                        if (line.getItm8() == null || line.getOrderedQuantity() == null
                                || line.getQuantity() == null) {
                            return false;
                        }
                        present.put(line.getItm8(), List.of(line.getOrderedQuantity().stripTrailingZeros(),
                                line.getQuantity().stripTrailingZeros()));
                    }
                    return present.equals(changes);
                }).map(TransferNote::getId).findFirst().orElse(null);
    }

    // --- dokument z raportu ---

    /** Po imporcie raportu dokumentów: MM z aplikacji dostaje swój dokument, a zamówienie przypięty ruch. */
    @EventListener
    public void afterDocumentsImported(DocumentService.DocumentsImported event) {
        try {
            linkDocuments(event.storeId());
        } catch (RuntimeException e) {
            log.warn("Dokumenty MM z aplikacji po imporcie w sklepie {}", event.storeId(), e);
        }
    }

    private record Linked(UUID noteId, UUID documentId, TransferNoteKind kind, UUID orderId, UUID targetStoreId,
            UUID sourceDocumentId, UUID userId, boolean differs) {
    }

    private void linkDocuments(UUID storeId) {
        List<Linked> linked = transaction.execute(status -> {
            List<TransferNote> approved = notes.findApproved(storeId, TransferNoteService.daysAgo(SOURCE_DAYS));
            Set<UUID> used = approved.stream().map(TransferNote::getDocumentId).filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            // Zaległa zamknięta opisem nie ma dokumentu: nowa MM z tym samym towarem to nie ona.
            List<TransferNote> waiting = approved.stream().filter(note -> note.getDocumentId() == null
                            && !note.isConfirmation())
                    .sorted(Comparator.comparing(TransferNote::getApprovedAt)).toList();
            if (waiting.isEmpty()) {
                return List.of();
            }
            LocalDate from = waiting.stream().map(TransferSourceService::searchDay).min(LocalDate::compareTo).orElseThrow();
            LocalDate to = TransferNoteService.approvedDay(waiting.getLast()).plusDays(DOCUMENT_DAYS);
            List<Document> found = documents.findDatedWithLines(storeId, DocumentType.MM, from.atStartOfDay(),
                    to.atStartOfDay());
            List<Linked> result = new ArrayList<>();
            for (TransferNote note : waiting) {
                Map<String, BigDecimal> wanted = own.quantities(note);
                LocalDate day = searchDay(note);
                List<Document> same = found.stream().filter(document -> !used.contains(document.getId())
                        && !document.getDocumentDate().toLocalDate().isBefore(day)
                        && document.getDocumentDate().toLocalDate().isBefore(day.plusDays(DOCUMENT_DAYS))
                        && (note.getKind() != TransferNoteKind.RECEIPT || document.isCorrection())
                        && TransferDocuments.quantities(document).equals(wanted)).toList();
                if (wanted.isEmpty() || same.size() != 1) {
                    continue;
                }
                Document document = same.getFirst();
                used.add(document.getId());
                note.document(document.getId(), document.getNumber());
                result.add(linked(note, document, false));
            }
            // Dopiero gdy zgodne dokumenty mają już swoją MM: przyjęcie, które w Mercalys ma inne ilości.
            for (TransferNote note : waiting) {
                if (note.getDocumentId() != null || note.getKind() != TransferNoteKind.RECEIPT) {
                    continue;
                }
                Set<String> wanted = own.quantities(note).keySet();
                LocalDate day = searchDay(note);
                List<Document> near = found.stream().filter(document -> !used.contains(document.getId())
                        && document.isCorrection() && !document.getDocumentDate().toLocalDate().isBefore(day)
                        && document.getDocumentDate().toLocalDate().isBefore(day.plusDays(DOCUMENT_DAYS)))
                        .filter(document -> {
                            Set<String> present = TransferDocuments.quantities(document).keySet();
                            return wanted.containsAll(present) && present.size() * 2 >= wanted.size();
                        }).toList();
                if (!wanted.isEmpty() && near.size() == 1) {
                    Document document = near.getFirst();
                    used.add(document.getId());
                    note.differentDocument(document.getId(), document.getNumber());
                    result.add(linked(note, document, true));
                }
            }
            return result;
        });
        linked.forEach(one -> finish(storeId, one));
        if (!linked.isEmpty()) {
            log.info("Raport dokumentów sklepu {}: rozpoznane MM z aplikacji {}", storeId, linked.size());
            live.publish(storeId, TransferNoteService.TOPIC, Map.of());
        }
    }

    /** Wprowadzona ręcznie bywa potwierdzona dopiero dzień po wejściu do Mercalys. */
    private static LocalDate searchDay(TransferNote note) {
        return note.getEnteredAt() == null ? TransferNoteService.approvedDay(note)
                : note.getCreatedAt().atZone(StoreTime.ZONE).toLocalDate();
    }

    /** Osoba wskazała dokument MM: reszta powiązań jak po raporcie. */
    @EventListener
    public void afterDocumentChosen(TransferNoteService.DocumentChosen event) {
        Linked one = transaction.execute(status -> {
            TransferNote note = service.load(event.storeId(), event.noteId());
            return linked(note, document(event.storeId(), note.getDocumentId()), false);
        });
        finish(event.storeId(), one);
        live.publish(event.storeId(), TransferNoteService.TOPIC, Map.of());
    }

    private void finish(UUID storeId, Linked one) {
        if (one.kind() == TransferNoteKind.RECEIPT) {
            quietly(one, "przyjęcie", () -> receipts.settle(one.noteId(), true, one.differs()));
            return;
        }
        if (one.kind() == TransferNoteKind.REVERSAL) {
            if (one.sourceDocumentId() != null) {
                quietly(one, "poprawka", () -> corrections.attach(storeId, DocumentType.MM.name(),
                        one.sourceDocumentId(), one.documentId(), one.userId()));
            }
            return;
        }
        if (one.orderId() != null) {
            quietly(one, "zamówienie", () -> deliOrders.linkDocument(storeId, one.orderId(), one.documentId(),
                    one.userId()));
        }
        // MM z kolektora nie ma osoby, na którą zapisałby się wpis w Dokumentach; rozlicza się po samej MM.
        if (one.targetStoreId() != null && one.userId() != null) {
            quietly(one, "sklep", () -> transfers.setTarget(storeId, DocumentType.MM.name(), one.documentId(),
                    one.targetStoreId(), one.userId()));
        }
        // Drugi sklep mógł już przyjąć tę MM, zanim jej dokument trafił do raportu.
        quietly(one, "przyjęcie", () -> receipts.settle(one.noteId(), true, false));
    }

    private Linked linked(TransferNote note, Document document, boolean differs) {
        // Korekty przyjęcia bez wydania nie przypina się w Dokumentach: poprawia się tam tylko wydania.
        UUID source = note.getSourceDocumentId() != null ? note.getSourceDocumentId()
                : note.getSourceNoteId() == null || service.correctsReceipt(note) ? null
                        : notes.findById(note.getSourceNoteId()).map(TransferNote::getDocumentId).orElse(null);
        return new Linked(note.getId(), document.getId(), note.getKind(), order(note.getDeliOrderId()),
                note.getTargetStoreId(), source, note.getApprovedById(), differs);
    }

    /** Osoba mogła podpiąć dokument wcześniej ręcznie: to nie jest błąd importu. */
    private static void quietly(Linked one, String what, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            log.info("MM {}: {} niepodpięte do dokumentu {}: {}", one.noteId(), what, one.documentId(),
                    e.getMessage());
        }
    }

    /** Zamówienie po połączeniu z innym: dokument należy do połączonego. */
    private UUID order(UUID id) {
        DeliOrder order = id == null ? null : orders.findById(id).orElse(null);
        while (order != null && order.getMergedInto() != null) {
            order = order.getMergedInto();
        }
        return order == null ? null : order.getId();
    }
}
