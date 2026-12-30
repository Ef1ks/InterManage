package com.intermanage.backend.transfernote.component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.document.entity.DocumentLine;
import com.intermanage.backend.document.entity.DocumentTransferTarget;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.repository.DocumentRepository;
import com.intermanage.backend.document.repository.DocumentTransferReceiptRepository;
import com.intermanage.backend.document.repository.DocumentTransferTargetRepository;
import com.intermanage.backend.document.service.DeliveryCorrectionService;
import com.intermanage.backend.transfernote.entity.TransferNote;
import com.intermanage.backend.transfernote.entity.TransferNoteKind;
import com.intermanage.backend.transfernote.entity.TransferNoteLine;
import com.intermanage.backend.transfernote.repository.TransferDismissedDocumentRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteLineRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteRepository;

/** Dokumenty MM z raportu, które nie należą jeszcze do żadnej MM w aplikacji. Wołać w transakcji. */
@Component
public class TransferDocuments {

    /** Tyle dni wstecz szukamy MM wprowadzonej wcześniej w Mercalys. */
    public static final int SEARCH_DAYS = 60;

    private final DocumentRepository documents;
    private final DocumentTransferTargetRepository targets;
    private final DocumentTransferReceiptRepository receipts;
    private final DeliveryCorrectionService corrections;
    private final TransferNoteRepository notes;
    private final TransferNoteLineRepository lines;
    private final TransferDismissedDocumentRepository dismissed;

    public TransferDocuments(DocumentRepository documents, DocumentTransferTargetRepository targets,
            DocumentTransferReceiptRepository receipts, DeliveryCorrectionService corrections,
            TransferNoteRepository notes, TransferNoteLineRepository lines,
            TransferDismissedDocumentRepository dismissed) {
        this.documents = documents;
        this.targets = targets;
        this.receipts = receipts;
        this.corrections = corrections;
        this.notes = notes;
        this.lines = lines;
        this.dismissed = dismissed;
    }

    private List<Document> since(UUID storeId, LocalDate from) {
        return documents.findDatedWithLines(storeId, DocumentType.MM, from.atStartOfDay(),
                LocalDate.now(StoreTime.ZONE).plusDays(1).atStartOfDay());
    }

    /** Wydania (zakup na minus) bez MM z aplikacji, także odrzucone jako „nie dla sklepu”. */
    public List<Document> issues(UUID storeId, LocalDate from) {
        List<Document> found = since(storeId, from).stream().filter(Document::isCorrectable).toList();
        Set<UUID> used = used(found);
        return found.stream().filter(document -> !used.contains(document.getId())).toList();
    }

    /** Przyjęcia (zakup na plus), które nie potwierdzają innej MM i nie są poprawą własnej. */
    public List<Document> receipts(UUID storeId, LocalDate from) {
        List<Document> found = since(storeId, from).stream().filter(Document::isCorrection).toList();
        if (found.isEmpty()) {
            return found;
        }
        Set<UUID> used = used(found);
        used.addAll(corrections.deliveriesOf(found).keySet());
        receipts.findActiveByDocumentIds(ids(found)).forEach(one -> used.add(one.getDocument().getId()));
        return found.stream().filter(document -> !used.contains(document.getId())).toList();
    }

    private Set<UUID> used(List<Document> found) {
        return found.isEmpty() ? new HashSet<>() : new HashSet<>(notes.findUsedDocuments(ids(found)));
    }

    /** Dokument nie należy do innej MM z aplikacji ani nie jest wydaniem dla innego sklepu. */
    public boolean free(UUID documentId, TransferNote note) {
        return notes.findUsedDocuments(List.of(documentId)).isEmpty() && (note.getKind() == TransferNoteKind.RECEIPT
                ? receipts.findActiveByDocumentIds(List.of(documentId)).isEmpty()
                : targets.findActive(documentId)
                        .filter(target -> !target.getTargetStore().getId().equals(note.getTargetStoreId())).isEmpty());
    }

    public static List<UUID> ids(Collection<Document> found) {
        return found.stream().map(Document::getId).toList();
    }

    /**
     * Dokumenty, które wyglądają na tę MM: te same artykuły i ilości. Wydanie wskazane w Dokumentach dla innego sklepu
     * niż na MM odpada.
     */
    public List<Document> same(TransferNote note) {
        LocalDate from = LocalDate.now(StoreTime.ZONE).minusDays(SEARCH_DAYS);
        Map<String, BigDecimal> wanted = quantities(note);
        if (wanted.isEmpty()) {
            return List.of();
        }
        boolean received = note.getKind() == TransferNoteKind.RECEIPT;
        List<Document> found = (received ? receipts(note.getStoreId(), from) : issues(note.getStoreId(), from))
                .stream().filter(document -> quantities(document).equals(wanted)).toList();
        if (found.isEmpty() || received) {
            return found;
        }
        Set<UUID> excluded = new HashSet<>();
        for (DocumentTransferTarget target : targets.findActive(ids(found))) {
            if (!target.getTargetStore().getId().equals(note.getTargetStoreId())) {
                excluded.add(target.getDocument().getId());
            }
        }
        dismissed.findActive(ids(found)).forEach(one -> excluded.add(one.getDocumentId()));
        return found.stream().filter(document -> !excluded.contains(document.getId())).toList();
    }

    /** Ilości MM ze znakiem jak w raporcie, bez zer. */
    public Map<String, BigDecimal> quantities(TransferNote note) {
        Map<String, BigDecimal> result = new HashMap<>();
        // Przyjęcie ma w raporcie ilości na minusie.
        boolean received = note.getKind() == TransferNoteKind.RECEIPT;
        lines.findByNoteIdOrderByPosition(note.getId()).stream()
                .filter(line -> line.counts() && line.getItm8() != null)
                .forEach((TransferNoteLine line) -> result.merge(line.getItm8(), received
                        ? line.getQuantity().negate() : line.getQuantity(), BigDecimal::add));
        return plain(result);
    }

    /** W kolejności dokumentu. */
    public static Map<String, BigDecimal> quantities(Document document) {
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        for (DocumentLine line : document.getLines()) {
            if (line.getQuantity() != null) {
                result.merge(line.getItm8(), line.getQuantity(), BigDecimal::add);
            }
        }
        return plain(result);
    }

    /** Ilości po EAN-ie, do porównania dwóch sklepów: ITM8 tego samego towaru bywa w nich inny. */
    public static Map<String, BigDecimal> byEan(Document document, boolean negated) {
        Map<String, BigDecimal> result = new HashMap<>();
        for (DocumentLine line : document.getLines()) {
            if (line.getQuantity() != null) {
                String ean = TransferArticles.key(line.getEan());
                result.merge(ean.isEmpty() ? "itm8:" + line.getItm8() : ean,
                        negated ? line.getQuantity().negate() : line.getQuantity(), BigDecimal::add);
            }
        }
        return plain(result);
    }

    private static Map<String, BigDecimal> plain(Map<String, BigDecimal> values) {
        values.values().removeIf(value -> value.signum() == 0);
        values.replaceAll((key, value) -> value.stripTrailingZeros());
        return values;
    }
}
