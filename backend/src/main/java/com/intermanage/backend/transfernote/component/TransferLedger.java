package com.intermanage.backend.transfernote.component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.dto.CorrectedDelivery;
import com.intermanage.backend.document.entity.DeliveryCorrection;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.document.entity.DocumentLine;
import com.intermanage.backend.document.entity.DocumentTransferTarget;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.repository.DocumentRepository;
import com.intermanage.backend.document.repository.DocumentTransferTargetRepository;
import com.intermanage.backend.document.service.DeliveryCorrectionService;
import com.intermanage.backend.document.service.DocumentTransferService;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.transfernote.dto.TransferMovement;
import com.intermanage.backend.transfernote.dto.TransferMovement.LineStatus;
import com.intermanage.backend.transfernote.dto.TransferMovement.Status;
import com.intermanage.backend.transfernote.dto.TransferSource;
import com.intermanage.backend.transfernote.entity.TransferExplanation;
import com.intermanage.backend.transfernote.entity.TransferNote;
import com.intermanage.backend.transfernote.entity.TransferNoteKind;
import com.intermanage.backend.transfernote.entity.TransferNoteLine;
import com.intermanage.backend.transfernote.repository.TransferExplanationRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteLineRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteRepository;

/**
 * Rozliczenie MM między sklepami: ile zostało wydane (po wycofaniach i poprawkach), ile drugi sklep przyjął i co się nie
 * zgadza. MM z aplikacji liczy się od chwili, gdy makro wprowadziło ją do Mercalys, a po raporcie dokumentów jej
 * dokument już jej nie powtarza. Wołać w transakcji.
 */
@Component
public class TransferLedger {

    private static final Instant BEGINNING = Instant.EPOCH;

    private final TransferNoteRepository notes;
    private final TransferNoteLineRepository lines;
    private final TransferExplanationRepository explanations;
    private final TransferNoteStates states;
    private final DocumentRepository documents;
    private final DocumentTransferTargetRepository targets;
    private final DocumentTransferService transfers;
    private final DeliveryCorrectionService corrections;
    private final StoreRepository stores;

    public TransferLedger(TransferNoteRepository notes, TransferNoteLineRepository lines,
            TransferExplanationRepository explanations, TransferNoteStates states, DocumentRepository documents,
            DocumentTransferTargetRepository targets, DocumentTransferService transfers,
            DeliveryCorrectionService corrections, StoreRepository stores) {
        this.notes = notes;
        this.lines = lines;
        this.explanations = explanations;
        this.states = states;
        this.documents = documents;
        this.targets = targets;
        this.transfers = transfers;
        this.corrections = corrections;
        this.stores = stores;
    }

    // --- ile wydano ---

    /**
     * Ilości na wydanej MM. {@code onlyDone}: tylko wycofania, które są już w Mercalys (tak widzi ją drugi sklep);
     * bez tego liczą też czekające, bo drugie obok nich zdjęłoby towar dwa razy.
     */
    public List<TransferSource.Line> issued(TransferNote note, boolean onlyDone) {
        if (note.getDocumentId() != null) {
            return issued(note.getStoreId(), documents.findWithLines(note.getStoreId(), DocumentType.MM,
                    note.getDocumentId()).orElseThrow(() -> ApiException.notFound("Nie ma takiej MM")), note.getId(),
                    onlyDone);
        }
        Map<String, TransferSource.Line> result = new LinkedHashMap<>();
        lines.findByNoteIdOrderByPosition(note.getId()).stream().filter(TransferNoteLine::counts)
                .forEach(line -> put(result, line.getItm8(), line.getEan(), line.getName(), line.getUnit(),
                        line.getQuantity()));
        change(result, notes.findReversals(note.getStoreId(), note.getId(), null), onlyDone);
        return left(result);
    }

    /**
     * MM wydana ma w raporcie ilości na plus (minus ma zakup), a jej poprawa na minus, czyli tak samo jak linie MM z
     * aplikacji. Poprawy przypięte w Dokumentach już liczą.
     */
    public List<TransferSource.Line> issued(UUID storeId, Document document, UUID noteId, boolean onlyDone) {
        List<DeliveryCorrection> attached = corrections.correctionsOf(List.of(document))
                .getOrDefault(document.getId(), List.of());
        CorrectedDelivery corrected = corrections.corrected(document,
                corrections.correctionDocuments(storeId, attached));
        Map<String, TransferSource.Line> result = new LinkedHashMap<>();
        corrected.lines().stream().filter(line -> line.quantity() != null).forEach(line -> put(result, line.itm8(),
                line.ean(), line.name(), line.unit(), line.quantity()));
        Set<UUID> counted = attached.stream().map(link -> link.getCorrection().getId()).collect(Collectors.toSet());
        change(result, notes.findReversals(storeId, noteId, document.getId()).stream()
                .filter(note -> note.getDocumentId() == null || !counted.contains(note.getDocumentId())).toList(),
                onlyDone);
        return left(result);
    }

    private void change(Map<String, TransferSource.Line> result, List<TransferNote> reversals, boolean onlyDone) {
        lines.findByNoteIdIn(reversals.stream().filter(note -> !onlyDone || states.done(note))
                .map(TransferNote::getId).toList()).stream()
                .filter(TransferNoteLine::counts).forEach(line -> put(result, line.getItm8(), line.getEan(),
                        line.getName(), line.getUnit(), line.getQuantity()));
    }

    private static void put(Map<String, TransferSource.Line> result, String itm8, String ean, String name, String unit,
            BigDecimal quantity) {
        result.merge(itm8, new TransferSource.Line(itm8, ean, name, unit, quantity),
                (a, b) -> new TransferSource.Line(a.itm8(), a.ean(), a.name(), a.unit(),
                        a.quantity().add(b.quantity())));
    }

    private static List<TransferSource.Line> left(Map<String, TransferSource.Line> found) {
        return found.values().stream().filter(line -> line.quantity().signum() > 0).toList();
    }

    // --- wydano i przyjęto ---

    /** Artykuł MM; {@code underway}: ile jest w przyjęciach, których makro jeszcze nie skończyło. */
    public record Item(String itm8, String ean, String name, String unit, BigDecimal issued, BigDecimal received,
            BigDecimal underway) {

        /** Ile można jeszcze przyjąć. */
        public BigDecimal left() {
            return issued.subtract(received).subtract(underway).max(BigDecimal.ZERO);
        }
    }

    /** Rozliczona MM razem z tym, z czego powstała. */
    public record Movement(TransferNote note, DocumentTransferTarget target, List<Item> items,
            TransferMovement summary) {
    }

    /** Wszystkie MM sklepu (wydane i przyjęte) z dni {@code from}..{@code to} włącznie, od najnowszej. */
    public List<Movement> between(UUID storeId, LocalDate from, LocalDate to) {
        Instant start = from == null ? BEGINNING : from.atStartOfDay(StoreTime.ZONE).toInstant();
        Instant end = to.plusDays(1).atStartOfDay(StoreTime.ZONE).toInstant();
        List<TransferNote> issued = notes.findIssued(storeId, start, end).stream().filter(states::done).toList();
        List<DocumentTransferTarget> pointed = targets.findBetween(storeId,
                from == null ? LocalDate.of(2000, 1, 1).atStartOfDay() : from.atStartOfDay(),
                to.plusDays(1).atStartOfDay());
        List<Movement> result = new ArrayList<>(movements(issued, withoutNote(pointed)));
        notes.findUnissued(storeId, start, end).stream().filter(states::done)
                .forEach(note -> result.add(unissued(note)));
        result.sort(Comparator.comparing((Movement movement) -> movement.summary().date(), Comparator.reverseOrder())
                .thenComparing(movement -> movement.summary().number(), Comparator.reverseOrder()));
        return result;
    }

    /** MM wydane dla sklepu, których nikt w nim jeszcze nie przyjął. */
    public List<Movement> waiting(UUID storeId) {
        Instant end = Instant.now().plusSeconds(60);
        List<TransferNote> issued = notes.findIssued(storeId, BEGINNING, end).stream()
                .filter(note -> storeId.equals(note.getTargetStoreId())).toList();
        List<UUID> ids = issued.stream().map(TransferNote::getId).toList();
        List<UUID> documentIds = issued.stream().map(TransferNote::getDocumentId).filter(Objects::nonNull).toList();
        List<TransferNote> receipts = ids.isEmpty() ? List.of() : notes.findReceipts(ids, documentIds);
        Set<UUID> started = new HashSet<>();
        receipts.forEach(receipt -> {
            started.add(receipt.getSourceNoteId());
            started.add(receipt.getSourceDocumentId());
        });
        // Najpierw tanie odsianie przyjętych, dopiero potem stan makra i pozycje reszty.
        List<TransferNote> open = issued.stream().filter(note -> !started.contains(note.getId())
                && (note.getDocumentId() == null || !started.contains(note.getDocumentId())))
                .filter(states::done).toList();
        return movements(open, withoutNote(targets.findPending(storeId))).stream()
                .filter(movement -> movement.summary().status() == Status.WAITING && !movement.items().isEmpty())
                .sorted(Comparator.comparing(movement -> movement.summary().date())).toList();
    }

    /** Dokument, który jest MM z aplikacji, rozlicza się razem z nią. */
    private List<DocumentTransferTarget> withoutNote(List<DocumentTransferTarget> pointed) {
        if (pointed.isEmpty()) {
            return List.of();
        }
        Set<UUID> known = notes.findIssuedByDocuments(pointed.stream().map(one -> one.getDocument().getId()).toList())
                .stream().map(TransferNote::getDocumentId).collect(Collectors.toSet());
        return pointed.stream().filter(one -> !known.contains(one.getDocument().getId())).toList();
    }

    /**
     * Jedna MM z punktu widzenia sklepu, który ją wydał albo ma przyjąć. Wskazuje ją dokładnie jedno id, jak w
     * {@link TransferMovement}.
     */
    public Movement find(UUID storeId, UUID noteId, UUID documentId, UUID receiptId) {
        if (receiptId != null) {
            return notes.findById(receiptId).filter(note -> seenBy(note, storeId) && note.getSourceNoteId() == null
                    && note.getSourceDocumentId() == null && states.done(note)).map(this::unissued)
                    .orElseThrow(TransferLedger::unknown);
        }
        if (noteId != null) {
            TransferNote note = notes.findById(noteId).filter(found -> seenBy(found, storeId)
                    && found.getTargetStoreId() != null && found.getCancelledAt() == null && states.done(found))
                    .orElseThrow(TransferLedger::unknown);
            return movements(List.of(note), List.of()).stream().findFirst().orElseThrow(TransferLedger::unknown);
        }
        if (documentId == null) {
            throw unknown();
        }
        TransferNote own = notes.findIssuedByDocuments(List.of(documentId)).stream().findFirst().orElse(null);
        if (own != null) {
            return find(storeId, own.getId(), null, null);
        }
        DocumentTransferTarget target = targets.findActive(documentId)
                .filter(found -> found.getTargetStore().getId().equals(storeId)
                        || found.getDocument().getStore().getId().equals(storeId)).orElseThrow(TransferLedger::unknown);
        return movements(List.of(), List.of(target)).getFirst();
    }

    private static ApiException unknown() {
        return ApiException.notFound("Nie ma takiej MM");
    }

    private static boolean seenBy(TransferNote note, UUID storeId) {
        return storeId.equals(note.getStoreId()) || storeId.equals(note.getTargetStoreId());
    }

    private List<Movement> movements(List<TransferNote> issued, List<DocumentTransferTarget> pointed) {
        List<UUID> noteIds = issued.stream().filter(note -> note.getKind()
                == TransferNoteKind.ISSUE).map(TransferNote::getId).toList();
        Set<UUID> documentIds = new HashSet<>();
        issued.stream().map(TransferNote::getDocumentId).filter(Objects::nonNull).forEach(documentIds::add);
        pointed.forEach(one -> documentIds.add(one.getDocument().getId()));
        if (noteIds.isEmpty() && documentIds.isEmpty()) {
            return List.of();
        }
        List<TransferNote> receipts = notes.findReceipts(noteIds, documentIds);
        Map<UUID, TransferMovement.Explanation> explained = explained(noteIds, documentIds);
        Map<UUID, DocumentTransferTarget> pointedNotes = documentIds.isEmpty() ? Map.of()
                : targets.findActive(documentIds).stream().collect(Collectors.toMap(
                        one -> one.getDocument().getId(), one -> one, (a, b) -> a));
        List<Movement> result = new ArrayList<>();
        for (TransferNote note : issued) {
            if (!noteIds.contains(note.getId())) {
                continue;
            }
            DocumentTransferTarget target = note.getDocumentId() == null ? null
                    : pointedNotes.get(note.getDocumentId());
            List<TransferNote> own = receipts.stream().filter(receipt -> note.getId().equals(receipt.getSourceNoteId())
                    || note.getDocumentId() != null && note.getDocumentId().equals(receipt.getSourceDocumentId()))
                    .toList();
            result.add(movement(note, target, issued(note, true), own, explained.get(note.getId())));
        }
        for (DocumentTransferTarget target : pointed) {
            UUID id = target.getDocument().getId();
            // Ilości wydane w raporcie bywają z minusem, więc bierzemy je z Dokumentów, gdzie znak jest już zdjęty.
            Map<String, TransferSource.Line> sent = new LinkedHashMap<>();
            transfers.lines(target).forEach(line -> put(sent, line.itm8(), line.ean(), line.name(), line.unit(),
                    line.sent()));
            result.add(movement(null, target, left(sent), receipts.stream()
                    .filter(receipt -> id.equals(receipt.getSourceDocumentId())).toList(), explained.get(id)));
        }
        return result;
    }

    private Movement movement(TransferNote note, DocumentTransferTarget target, List<TransferSource.Line> issued,
            List<TransferNote> receipts, TransferMovement.Explanation explanation) {
        Map<String, Item> items = new LinkedHashMap<>();
        issued.forEach(line -> items.put(line.itm8(), new Item(line.itm8(), line.ean(), line.name(), line.unit(),
                line.quantity(), BigDecimal.ZERO, BigDecimal.ZERO)));
        List<TransferMovement.Receipt> done = new ArrayList<>();
        UUID open = null;
        for (TransferNote receipt : receipts) {
            boolean finished = states.done(receipt);
            if (finished) {
                done.add(receipt(receipt));
            } else {
                open = receipt.getId();
            }
            for (Received line : received(receipt)) {
                String key = line.sourceItm8() != null ? line.sourceItm8() : "+" + line.itm8();
                items.merge(key, new Item(line.itm8(), line.ean(), line.name(), line.unit(), BigDecimal.ZERO,
                        finished ? line.quantity() : BigDecimal.ZERO, finished ? BigDecimal.ZERO : line.quantity()),
                        (a, b) -> new Item(a.itm8(), a.ean(), a.name(), a.unit(), a.issued(),
                                a.received().add(b.received()), a.underway().add(b.underway())));
            }
        }
        if (receipts.isEmpty() && target != null && (target.getEnteredAt() != null || target.getReceipt() != null)) {
            done.add(byHand(target));
            transfers.lines(target).forEach(line -> items.computeIfPresent(line.itm8(), (itm8, item) -> new Item(
                    item.itm8(), item.ean(), item.name(), item.unit(), item.issued(),
                    item.received().add(line.received()), item.underway())));
        }
        List<Item> found = List.copyOf(items.values());
        Status status = done.isEmpty() ? open == null ? Status.WAITING : Status.UNDERWAY
                : found.stream().allMatch(item -> item.issued().compareTo(item.received()) == 0) ? Status.RECEIVED
                        : Status.DIFFERENCE;
        UUID fromId = note != null ? note.getStoreId() : target.getDocument().getStore().getId();
        UUID toId = note != null ? note.getTargetStoreId() : target.getTargetStore().getId();
        return new Movement(note, target, found, new TransferMovement(note == null ? null : note.getId(),
                note != null ? note.getDocumentId() : target.getDocument().getId(), null,
                target == null ? null : target.getId(),
                note != null ? number(note) : target.getDocument().getNumber(),
                note != null ? approvedDay(note) : target.getDocument().getDocumentDate().toLocalDate(),
                fromId, label(fromId), toId, note != null ? note.getTargetName() : label(target.getTargetStore()),
                status, done, open, explanation, lines(found, !done.isEmpty())));
    }

    /** Przyjęcie, do którego drugi sklep nie ma wydania w aplikacji. */
    private Movement unissued(TransferNote receipt) {
        List<Item> items = received(receipt).stream().map(line -> new Item(line.itm8(), line.ean(), line.name(),
                line.unit(), BigDecimal.ZERO, line.quantity(), BigDecimal.ZERO)).toList();
        return new Movement(receipt, null, items, new TransferMovement(null, null, receipt.getId(), null,
                number(receipt), approvedDay(receipt), receipt.getTargetStoreId(), receipt.getTargetName(),
                receipt.getStoreId(), label(receipt.getStoreId()), Status.UNISSUED, List.of(receipt(receipt)), null,
                explained(List.of(receipt.getId()), List.of()).get(receipt.getId()), lines(items, true)));
    }

    private static List<TransferMovement.Line> lines(List<Item> items, boolean received) {
        return items.stream().filter(item -> item.issued().signum() > 0 || item.received().signum() > 0)
                .map(item -> new TransferMovement.Line(item.itm8(), item.ean(), item.name(), item.unit(),
                        item.issued(), item.received(), item.received().subtract(item.issued()),
                        status(item, received))).toList();
    }

    private static LineStatus status(Item item, boolean received) {
        int compared = item.received().compareTo(item.issued());
        if (item.issued().signum() == 0) {
            return LineStatus.UNISSUED;
        }
        if (compared == 0) {
            return LineStatus.RECEIVED;
        }
        if (item.received().signum() == 0) {
            return received && item.underway().signum() == 0 ? LineStatus.MISSING : LineStatus.WAITING;
        }
        return compared < 0 ? LineStatus.PARTIAL : LineStatus.EXCESS;
    }

    private record Received(String sourceItm8, String itm8, String ean, String name, String unit,
            BigDecimal quantity) {
    }

    /** Pozycje przyjęcia; gdy dokument z Mercalys ma inne ilości, liczą się te z dokumentu. */
    private List<Received> received(TransferNote receipt) {
        List<TransferNoteLine> counted = lines.findByNoteIdOrderByPosition(receipt.getId()).stream()
                .filter(TransferNoteLine::counts).toList();
        Map<String, BigDecimal> real = receipt.isDocumentDiffers() ? documentQuantities(receipt) : null;
        List<Received> result = new ArrayList<>();
        for (TransferNoteLine line : counted) {
            BigDecimal quantity = line.getQuantity();
            if (real != null) {
                // Dwie linie jednego artykułu: całą ilość dokumentu dostaje pierwsza.
                quantity = real.getOrDefault(line.getItm8(), BigDecimal.ZERO);
                real.remove(line.getItm8());
            }
            if (quantity.signum() != 0) {
                result.add(new Received(line.getSourceItm8(), line.getItm8(), line.getEan(), line.getName(),
                        line.getUnit(), quantity));
            }
        }
        return result;
    }

    private Map<String, BigDecimal> documentQuantities(TransferNote receipt) {
        Map<String, BigDecimal> result = new HashMap<>();
        documents.findWithLines(receipt.getStoreId(), DocumentType.MM, receipt.getDocumentId())
                .map(Document::getLines).orElse(List.of()).stream().filter(line -> line.getQuantity() != null)
                .forEach((DocumentLine line) -> result.merge(line.getItm8(), line.getQuantity().negate(),
                        BigDecimal::add));
        return result;
    }

    private static TransferMovement.Receipt receipt(TransferNote note) {
        return new TransferMovement.Receipt(note.getId(), number(note), approvedDay(note),
                note.getApprovedBy() == null ? null : note.getApprovedBy().getDisplayName());
    }

    /** Przyjęcie oznaczone w Dokumentach, bez makra. */
    private static TransferMovement.Receipt byHand(DocumentTransferTarget target) {
        if (target.getReceipt() != null) {
            Document document = target.getReceipt().getDocument();
            return new TransferMovement.Receipt(null, document.getNumber(), document.getDocumentDate().toLocalDate(),
                    null);
        }
        return new TransferMovement.Receipt(null, null, target.getEnteredAt().atZone(StoreTime.ZONE).toLocalDate(),
                target.getEnteredBy() == null ? null : target.getEnteredBy().getDisplayName());
    }

    private Map<UUID, TransferMovement.Explanation> explained(Collection<UUID> noteIds, Collection<UUID> documentIds) {
        Map<UUID, TransferMovement.Explanation> result = new HashMap<>();
        for (TransferExplanation one : explanations.findActive(noteIds, documentIds)) {
            result.put(one.getNoteId() != null ? one.getNoteId() : one.getDocumentId(),
                    new TransferMovement.Explanation(one.getId(), one.getDescription(),
                            one.getCreatedBy().getDisplayName(), one.getCreatedAt()));
        }
        return result;
    }

    // --- numer i nazwa ---

    /** Numer dokumentu dla drugiego sklepu: z Mercalys, a do czasu raportu ze znacznika pliku. */
    public static String number(TransferNote note) {
        if (note.getDocumentNumber() != null) {
            return note.getDocumentNumber();
        }
        String[] parts = note.getFileName().split("_");
        return "MM-" + approvedDay(note).format(DateTimeFormatter.BASIC_ISO_DATE)
                + (parts.length > 3 ? "-" + parts[3] : "");
    }

    public static LocalDate approvedDay(TransferNote note) {
        return note.getApprovedAt().atZone(StoreTime.ZONE).toLocalDate();
    }

    public static String label(Store store) {
        return store.getNumber() + " " + store.getName();
    }

    private String label(UUID storeId) {
        return stores.findById(storeId).map(TransferLedger::label).orElse("Sklep nieznany");
    }
}
