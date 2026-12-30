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
import com.intermanage.backend.transfernote.entity.TransferDismissal;
import com.intermanage.backend.transfernote.entity.TransferDispute;
import com.intermanage.backend.transfernote.entity.TransferExplanation;
import com.intermanage.backend.transfernote.entity.TransferNote;
import com.intermanage.backend.transfernote.entity.TransferNoteKind;
import com.intermanage.backend.transfernote.entity.TransferNoteLine;
import com.intermanage.backend.transfernote.repository.TransferControlStartRepository;
import com.intermanage.backend.transfernote.repository.TransferDismissalRepository;
import com.intermanage.backend.transfernote.repository.TransferDisputeRepository;
import com.intermanage.backend.transfernote.repository.TransferExplanationRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteLineRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteRepository;

/**
 * Rozliczenie MM między sklepami: ile zostało wydane (po wycofaniach i poprawkach), ile drugi sklep przyjął i co się nie
 * zgadza. MM z aplikacji liczy się od utworzenia (towar jedzie, zanim makro skończy), a po raporcie dokumentów jej
 * dokument już jej nie powtarza. Wołać w transakcji.
 */
@Component
public class TransferLedger {

    private static final Instant BEGINNING = Instant.EPOCH;

    private final TransferNoteRepository notes;
    private final TransferNoteLineRepository lines;
    private final TransferExplanationRepository explanations;
    private final TransferDisputeRepository disputes;
    private final TransferDismissalRepository dismissals;
    private final TransferNoteStates states;
    private final DocumentRepository documents;
    private final DocumentTransferTargetRepository targets;
    private final DocumentTransferService transfers;
    private final DeliveryCorrectionService corrections;
    private final StoreRepository stores;
    private final TransferControlStartRepository controlStart;

    public TransferLedger(TransferNoteRepository notes, TransferNoteLineRepository lines,
            TransferExplanationRepository explanations, TransferDisputeRepository disputes,
            TransferDismissalRepository dismissals,
            TransferNoteStates states, DocumentRepository documents,
            DocumentTransferTargetRepository targets, DocumentTransferService transfers,
            DeliveryCorrectionService corrections, StoreRepository stores,
            TransferControlStartRepository controlStart) {
        this.notes = notes;
        this.lines = lines;
        this.explanations = explanations;
        this.disputes = disputes;
        this.dismissals = dismissals;
        this.states = states;
        this.documents = documents;
        this.targets = targets;
        this.transfers = transfers;
        this.corrections = corrections;
        this.stores = stores;
        this.controlStart = controlStart;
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
                .forEach(line -> put(result, line.getItm8(), line.getEan(), line.getName(), line.getBrand(),
                        line.getUnit(), line.getQuantity()));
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
                line.ean(), line.name(), line.brand(), line.unit(), line.quantity()));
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
                        line.getName(), line.getBrand(), line.getUnit(), line.getQuantity()));
    }

    private static void put(Map<String, TransferSource.Line> result, String itm8, String ean, String name,
            String brand, String unit, BigDecimal quantity) {
        result.merge(itm8, new TransferSource.Line(itm8, ean, name, brand, unit, quantity),
                (a, b) -> new TransferSource.Line(a.itm8(), a.ean(), a.name(), a.brand(), a.unit(),
                        a.quantity().add(b.quantity())));
    }

    private static List<TransferSource.Line> left(Map<String, TransferSource.Line> found) {
        return found.values().stream().filter(line -> line.quantity().signum() > 0).toList();
    }

    // --- wydano i przyjęto ---

    /**
     * Artykuł MM. {@code key}: ITM8 sklepu wydającego, a towar spoza MM ma „+” i ITM8 przyjmującego. {@code underway}:
     * ile jest w przyjęciach, których makro jeszcze nie skończyło. {@code counted}: ile razem wejdzie do Mercalys z
     * przyjęciem, które jest w toku (czeka na komputer albo na makro).
     */
    public record Item(String key, String itm8, String ean, String name, String brand, String unit, BigDecimal issued,
            BigDecimal received, BigDecimal underway, BigDecimal counted) {

        private Item plus(BigDecimal moreReceived, BigDecimal moreUnderway, BigDecimal moreCounted) {
            return new Item(key, itm8, ean, name, brand, unit, issued, received.add(moreReceived),
                    underway.add(moreUnderway), moreCounted == null ? counted
                            : counted == null ? moreCounted : counted.add(moreCounted));
        }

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
        List<TransferNote> issued = notes.findIssued(storeId, start, end);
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

    /** Przyjęcia tego sklepu i od tego sklepu, które nie mają wydania ani korekty, bez względu na wiek. */
    public List<Movement> unpaired(UUID storeId) {
        return notes.findUnissued(storeId, BEGINNING, Instant.now().plusSeconds(60)).stream().filter(states::done)
                .map(this::unissued).filter(movement -> movement.summary().status() == Status.UNISSUED).toList();
    }

    /** MM, które magazynier ma przeliczyć: bez zaległych sprzed kontroli ilości i usuniętych z listy. */
    public List<Movement> toCount(UUID storeId) {
        return waiting(storeId).stream().filter(movement -> !movement.summary().legacy()
                && movement.summary().dismissal() == null).toList();
    }

    /** MM wydane dla sklepu, których nikt w nim jeszcze nie przeliczył, razem z zaległymi. */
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
        List<TransferNote> open = issued.stream().filter(note -> !started.contains(note.getId())
                && (note.getDocumentId() == null || !started.contains(note.getDocumentId()))).toList();
        return movements(open, withoutNote(targets.findPending(storeId))).stream()
                .filter(movement -> movement.summary().status() == Status.WAITING)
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
            return notes.findById(receiptId).filter(note -> seenBy(note, storeId) && note.isUnissued()
                    && note.getApprovedAt() != null && states.done(note)).map(this::unissued)
                    .orElseThrow(TransferLedger::unknown);
        }
        if (noteId != null) {
            TransferNote note = notes.findById(noteId).filter(found -> seenBy(found, storeId)
                    && found.getKind() == TransferNoteKind.ISSUE && found.getTargetStoreId() != null
                    && found.getApprovedAt() != null && found.getCancelledAt() == null)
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

    /**
     * Poprawki sklepu wydającego do tej MM, od najstarszej, bez wycofania całej MM przed przeliczeniem; przy przyjęciu
     * bez wydania jego korekta.
     */
    public List<TransferMovement.Correction> corrections(TransferMovement movement) {
        if (movement.receipts().isEmpty()) {
            return List.of();
        }
        List<TransferNote> found = movement.receiptId() != null
                ? notes.findReversals(movement.toStoreId(), movement.receiptId(), null)
                : notes.findReversals(movement.fromStoreId(), movement.noteId(), movement.documentId());
        return found.stream()
                .sorted(Comparator.comparing(TransferNote::getApprovedAt))
                .map(note -> new TransferMovement.Correction(note.getId(), number(note),
                        note.getApprovedBy() == null ? null : note.getApprovedBy().getDisplayName(),
                        note.getApprovedAt(), states.done(note),
                        lines.findByNoteIdOrderByPosition(note.getId()).stream().filter(TransferNoteLine::counts)
                                .map(line -> new TransferMovement.CorrectionLine(line.getName(), line.getUnit(),
                                        line.getQuantity())).toList()))
                .toList();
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
        Map<UUID, TransferDispute> disputed = disputes.findOf(noteIds, documentIds).stream().collect(
                Collectors.toMap(TransferLedger::subject, one -> one, (a, b) -> b));
        Map<UUID, TransferMovement.Dismissal> dismissed = new HashMap<>();
        for (TransferDismissal one : dismissals.findActive(noteIds, documentIds)) {
            dismissed.put(one.getNoteId() != null ? one.getNoteId() : one.getDocumentId(),
                    new TransferMovement.Dismissal(one.getCreatedBy().getDisplayName(), one.getCreatedAt()));
        }
        List<TransferNote> fixes = notes.findUnconfirmedReversals(noteIds, documentIds).stream()
                .filter(note -> note.getApprovedAt() != null && !states.done(note)).toList();
        Map<UUID, DocumentTransferTarget> pointedNotes = documentIds.isEmpty() ? Map.of()
                : targets.findActive(documentIds).stream().collect(Collectors.toMap(
                        one -> one.getDocument().getId(), one -> one, (a, b) -> a));
        LocalDate start = controlStart.day();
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
            UUID fix = fixes.stream().filter(one -> note.getId().equals(one.getSourceNoteId())
                    || note.getDocumentId() != null && note.getDocumentId().equals(one.getSourceDocumentId()))
                    .map(TransferNote::getId).findFirst().orElse(null);
            List<TransferSource.Line> sent = issued(note, true);
            result.add(movement(note, target, sent, own, explained.get(note.getId()),
                    dismissed.get(note.getId()), disputed.get(note.getId()), fix,
                    sent.isEmpty() || fix != null && issued(note, false).isEmpty(), start));
        }
        for (DocumentTransferTarget target : pointed) {
            UUID id = target.getDocument().getId();
            // Ilości wydane w raporcie bywają z minusem, więc bierzemy je z Dokumentów, gdzie znak jest już zdjęty.
            Map<String, TransferSource.Line> sent = new LinkedHashMap<>();
            transfers.lines(target).forEach(line -> put(sent, line.itm8(), line.ean(), line.name(), line.brand(),
                    line.unit(), line.sent()));
            Map<String, TransferSource.Line> after = new LinkedHashMap<>(sent);
            List<TransferNote> own = notes.findReversals(target.getDocument().getStore().getId(), null, id).stream()
                    .filter(note -> note.getDocumentId() == null).toList();
            change(sent, own, true);
            change(after, own, false);
            result.add(movement(null, target, left(sent), receipts.stream()
                    .filter(receipt -> id.equals(receipt.getSourceDocumentId())).toList(), explained.get(id),
                    dismissed.get(id), disputed.get(id), fixes.stream().filter(fix -> id.equals(fix.getSourceDocumentId()))
                            .map(TransferNote::getId).findFirst().orElse(null), left(after).isEmpty(), start));
        }
        return result;
    }

    private Movement movement(TransferNote note, DocumentTransferTarget target, List<TransferSource.Line> issued,
            List<TransferNote> receipts, TransferMovement.Explanation explanation,
            TransferMovement.Dismissal dismissal, TransferDispute dispute,
            UUID correction, boolean withdrawn, LocalDate start) {
        Map<String, Item> items = new LinkedHashMap<>();
        issued.forEach(line -> items.put(line.itm8(), new Item(line.itm8(), line.itm8(), line.ean(), line.name(),
                line.brand(), line.unit(), line.quantity(), BigDecimal.ZERO, BigDecimal.ZERO, null)));
        List<TransferMovement.Receipt> done = new ArrayList<>();
        TransferNote open = null;
        Instant finishedAt = null;
        for (TransferNote receipt : receipts) {
            boolean entered = receipt.getApprovedAt() != null;
            boolean finished = entered && states.done(receipt);
            if (finished) {
                done.add(receipt(receipt));
                finishedAt = receipt.getDifferenceNotifiedAt() != null ? receipt.getDifferenceNotifiedAt()
                        : receipt.getApprovedAt();
            } else {
                open = receipt;
            }
            for (Received line : received(receipt)) {
                String key = line.sourceItm8() != null ? line.sourceItm8() : "+" + line.itm8();
                BigDecimal in = finished ? line.quantity() : BigDecimal.ZERO;
                BigDecimal moving = entered && !finished ? line.quantity() : BigDecimal.ZERO;
                BigDecimal counted = finished ? null : line.quantity();
                Item item = items.get(key);
                items.put(key, (item != null ? item : new Item(key, line.itm8(), line.ean(), line.name(), line.brand(),
                        line.unit(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, null))
                        .plus(in, moving, counted));
            }
        }
        boolean outside = receipts.isEmpty() && target != null
                && (target.getEnteredAt() != null || target.getReceipt() != null);
        if (outside) {
            done.add(byHand(target));
            finishedAt = target.getEnteredAt();
            transfers.lines(target).forEach(line -> items.computeIfPresent(line.itm8(),
                    (itm8, item) -> item.plus(line.received(), BigDecimal.ZERO, null)));
        }
        if (open != null) {
            // Nieprzyjęta pozycja nie ma linii z ilością, a ponowne przeliczenie to zmiana wobec wcześniejszej ilości.
            boolean recount = open.isRecount();
            items.replaceAll((key, item) -> item.plus(BigDecimal.ZERO, BigDecimal.ZERO,
                    recount ? item.received() : BigDecimal.ZERO));
        }
        List<Item> found = List.copyOf(items.values());
        boolean disputed = dispute != null && dispute.getResolvedAt() == null;
        Status status = open != null ? open.getApprovedAt() == null ? Status.COUNTED : Status.UNDERWAY
                : done.isEmpty() ? withdrawn ? Status.WITHDRAWN : Status.WAITING : disputed ? Status.RECOUNT
                        : found.stream().allMatch(item -> TransferQuantities.same(item.received(), item.issued()))
                                ? Status.RECEIVED : Status.DIFFERENCE;
        Instant since = switch (status) {
            case WAITING, WITHDRAWN -> note != null ? note.getApprovedAt() : target.getCreatedAt();
            case COUNTED -> open.getCountedAt();
            case UNDERWAY -> open.getApprovedAt();
            case RECOUNT -> dispute.getCreatedAt();
            default -> dispute != null && dispute.getResolvedAt() != null && (finishedAt == null
                    || dispute.getResolvedAt().isAfter(finishedAt)) ? dispute.getResolvedAt() : finishedAt;
        };
        LocalDate day = note != null ? approvedDay(note) : target.getDocument().getDocumentDate().toLocalDate();
        // MM z aplikacji podpięta do starego dokumentu z Mercalys też jest zaległa.
        LocalDate oldest = target != null && target.getDocument().getDocumentDate().toLocalDate().isBefore(day)
                ? target.getDocument().getDocumentDate().toLocalDate() : day;
        boolean legacy = status == Status.WAITING && oldest.isBefore(start);
        UUID fromId = note != null ? note.getStoreId() : target.getDocument().getStore().getId();
        UUID toId = note != null ? note.getTargetStoreId() : target.getTargetStore().getId();
        return new Movement(note, target, found, new TransferMovement(note == null ? null : note.getId(),
                note != null ? note.getDocumentId() : target.getDocument().getId(), null,
                target == null ? null : target.getId(),
                note != null ? number(note) : target.getDocument().getNumber(),
                day, fromId, label(fromId), toId, note != null ? note.getTargetName() : label(target.getTargetStore()),
                status, since, note == null ? null : issue(note), open == null ? null : count(open), dispute(dispute),
                done, List.of(), open == null ? null : open.getId(), correction, outside, legacy, explanation,
                status == Status.WAITING ? dismissal : null, lines(found, !done.isEmpty())));
    }

    private TransferMovement.Issue issue(TransferNote note) {
        String status = states.of(note);
        return new TransferMovement.Issue(status, status.equals("FAILED") ? note.getFailure() != null
                ? note.getFailure() : "Makro nie skończyło (protokół w Agencie sklepu)" : null, note.getAuthorName(),
                note.getEnteredAt() != null);
    }

    private static TransferMovement.Count count(TransferNote receipt) {
        return receipt.getCountedBy() == null ? null : new TransferMovement.Count(receipt.getId(),
                receipt.getCountedBy().getId(), receipt.getCountedBy().getDisplayName(), receipt.getCountedAt());
    }

    private static TransferMovement.Dispute dispute(TransferDispute one) {
        return one == null ? null : new TransferMovement.Dispute(one.getId(), one.getStoreId(), one.getDescription(),
                one.getCreatedBy().getDisplayName(), one.getCreatedAt(), one.getOutcome(),
                one.getResolvedBy() == null ? null : one.getResolvedBy().getDisplayName(), one.getResolvedAt());
    }

    private static UUID subject(TransferDispute one) {
        return one.getNoteId() != null ? one.getNoteId() : one.getDocumentId();
    }

    /** Przyjęcie, do którego drugi sklep nie ma wydania; korekta zawsze zdejmuje je w całości. */
    private Movement unissued(TransferNote receipt) {
        List<TransferNote> corrections = notes.findReversals(receipt.getStoreId(), receipt.getId(), null);
        boolean corrected = corrections.stream().anyMatch(states::done);
        UUID correction = corrected ? null : corrections.stream().map(TransferNote::getId).findFirst().orElse(null);
        TransferMovement.Receipt seen = receipt(receipt);
        List<Item> items = received(receipt).stream().map(line -> new Item("+" + line.itm8(), line.itm8(), line.ean(),
                line.name(), line.brand(), line.unit(), BigDecimal.ZERO, line.quantity(), BigDecimal.ZERO, null))
                .toList();
        return new Movement(receipt, null, items, new TransferMovement(null, null, receipt.getId(), null,
                number(receipt), seen.date(), receipt.getTargetStoreId(), receipt.getTargetName(),
                receipt.getStoreId(), label(receipt.getStoreId()), corrected ? Status.WITHDRAWN : Status.UNISSUED,
                receipt.getApprovedAt(), null, null, null, List.of(seen), List.of(), null, correction, false, false,
                explained(List.of(receipt.getId()), List.of()).get(receipt.getId()), null, lines(items, true)));
    }

    private static List<TransferMovement.Line> lines(List<Item> items, boolean received) {
        return items.stream().filter(item -> item.issued().signum() > 0 || item.received().signum() > 0
                        || item.underway().signum() > 0 || item.counted() != null && item.counted().signum() > 0)
                .map(item -> new TransferMovement.Line(item.key(), item.itm8(), item.ean(), item.name(), item.brand(),
                        item.unit(), item.issued(), item.counted(), item.received(),
                        TransferQuantities.difference(item.received(), item.issued()), status(item, received))).toList();
    }

    private static LineStatus status(Item item, boolean received) {
        int compared = TransferQuantities.difference(item.received(), item.issued()).signum();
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

    private record Received(String sourceItm8, String itm8, String ean, String name, String brand, String unit,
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
                        line.getBrand(), line.getUnit(), quantity));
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

    private TransferMovement.Receipt receipt(TransferNote note) {
        // Wskazany dokument bywa dużo starszy niż kliknięcie.
        LocalDate day = !note.isDocumentChosen() ? approvedDay(note)
                : documents.findHeader(note.getStoreId(), DocumentType.MM, note.getDocumentId())
                        .map(document -> document.getDocumentDate().toLocalDate()).orElse(approvedDay(note));
        return new TransferMovement.Receipt(note.getId(), note.isConfirmation() && note.getDocumentId() == null ? null
                : number(note), day,
                note.getApprovedBy() == null ? null : note.getApprovedBy().getDisplayName(),
                note.getCountedBy() == null ? null : note.getCountedBy().getDisplayName(), note.getEnteredAt() != null,
                note.getEnteredNote(), note.getLinkedBy() == null ? null : note.getLinkedBy().getDisplayName(),
                note.getLinkedAt());
    }

    /** Przyjęcie oznaczone w Dokumentach, bez makra. */
    private static TransferMovement.Receipt byHand(DocumentTransferTarget target) {
        if (target.getReceipt() != null) {
            Document document = target.getReceipt().getDocument();
            return new TransferMovement.Receipt(null, document.getNumber(), document.getDocumentDate().toLocalDate(),
                    null, null, false, null, null, null);
        }
        return new TransferMovement.Receipt(null, null, target.getEnteredAt().atZone(StoreTime.ZONE).toLocalDate(),
                target.getEnteredBy() == null ? null : target.getEnteredBy().getDisplayName(), null, false, null,
                null, null);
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
        String[] parts = note.getFileName() == null ? new String[0] : note.getFileName().split("_");
        return "MM-" + approvedDay(note).format(DateTimeFormatter.BASIC_ISO_DATE)
                + (parts.length > 3 ? "-" + parts[3] : "");
    }

    /** Numer w zdaniu: „MM 123” albo sam numer, gdy już zaczyna się od „MM”. */
    public static String named(String number) {
        return number != null && number.startsWith("MM") ? number : "MM " + number;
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
