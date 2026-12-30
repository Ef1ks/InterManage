package com.intermanage.backend.transfernote.service;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.transfernote.component.TransferArticles;
import com.intermanage.backend.transfernote.component.TransferLedger;
import com.intermanage.backend.transfernote.component.TransferNotices;
import com.intermanage.backend.transfernote.component.TransferOwnArticles;
import com.intermanage.backend.transfernote.component.TransferQuantities;
import com.intermanage.backend.transfernote.dto.TransferMovement;
import com.intermanage.backend.transfernote.dto.TransferMovement.Status;
import com.intermanage.backend.transfernote.dto.TransferNoteResponse;
import com.intermanage.backend.transfernote.entity.TransferDispute;
import com.intermanage.backend.transfernote.entity.TransferLineSource;
import com.intermanage.backend.transfernote.entity.TransferNote;
import com.intermanage.backend.transfernote.entity.TransferNoteKind;
import com.intermanage.backend.transfernote.entity.TransferNoteLine;
import com.intermanage.backend.transfernote.mapper.TransferNoteMapper;
import com.intermanage.backend.transfernote.repository.TransferDisputeRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteLineRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteRepository;

import tools.jackson.databind.json.JsonMapper;

/**
 * Różnica po przyjęciu MM: sklep wydający wprowadza u siebie samą zmianę („Wprowadź poprawki”: brak na minus, nadwyżka
 * na plus) albo prosi o ponowne przeliczenie („Nie zgadzam się”).
 */
@Service
public class TransferDifferenceService {

    private final TransferNoteService service;
    private final TransferLedger ledger;
    private final TransferOwnArticles own;
    private final TransferArticles articles;
    private final TransferNoteRepository notes;
    private final TransferNoteLineRepository lines;
    private final TransferDisputeRepository disputes;
    private final ProductRepository products;
    private final AppUserRepository users;
    private final TransferNotices notices;
    private final TransferNoteMapper mapper;
    private final JsonMapper json;
    private final TransactionTemplate transaction;

    public TransferDifferenceService(TransferNoteService service, TransferLedger ledger, TransferOwnArticles own,
            TransferArticles articles, TransferNoteRepository notes, TransferNoteLineRepository lines,
            TransferDisputeRepository disputes, ProductRepository products, AppUserRepository users,
            TransferNotices notices, TransferNoteMapper mapper, JsonMapper json, TransactionTemplate transaction) {
        this.service = service;
        this.ledger = ledger;
        this.own = own;
        this.articles = articles;
        this.notes = notes;
        this.lines = lines;
        this.disputes = disputes;
        this.products = products;
        this.users = users;
        this.notices = notices;
        this.mapper = mapper;
        this.json = json;
        this.transaction = transaction;
    }

    /** „Wprowadź poprawki”: szkic MM z samymi różnicami. Drugie kliknięcie otwiera ten sam szkic. */
    public TransferNoteResponse open(UUID storeId, UUID noteId, UUID documentId, UUID userId) {
        UUID id = transaction.execute(status -> {
            service.lock(storeId);
            TransferLedger.Movement movement = ledger.find(storeId, noteId, documentId, null);
            TransferMovement summary = movement.summary();
            if (!storeId.equals(summary.fromStoreId())) {
                throw ApiException.conflict("Poprawki wprowadza sklep, który wydał towar: " + summary.fromStore());
            }
            requireDifference(summary);
            List<TransferLedger.Item> changed = movement.items().stream()
                    .filter(item -> difference(item).signum() != 0).toList();
            UUID known = known(summary, changed, userId);
            return known != null ? known : create(storeId, movement, changed, userId);
        });
        notices.changed(storeId);
        return service.get(storeId, id);
    }

    private static void requireDifference(TransferMovement summary) {
        if (summary.status() == Status.RECOUNT) {
            throw ApiException.conflict(summary.toStore() + " liczy tę MM jeszcze raz, poczekaj na wynik");
        }
        if (summary.status() != Status.DIFFERENCE) {
            throw ApiException.conflict(summary.status() == Status.RECEIVED ? "Na tej MM wszystko się zgadza"
                    : "Ta MM nie jest jeszcze przyjęta w Mercalys w sklepie " + summary.toStore());
        }
        if (summary.correctionId() != null) {
            throw ApiException.conflict("Poprawki do tej MM są już w kolejce na komputerze sklepu");
        }
    }

    /** Szkic z tą samą różnicą; nieaktualne szkice odrzuca, żeby nikt nie zatwierdził starej różnicy. */
    private UUID known(TransferMovement summary, List<TransferLedger.Item> changed, UUID userId) {
        Map<String, BigDecimal> wanted = changed.stream().collect(Collectors.toMap(TransferLedger.Item::key,
                TransferDifferenceService::difference));
        List<UUID> none = List.of();
        UUID result = null;
        for (TransferNote draft : notes.findUnconfirmedReversals(summary.noteId() == null ? none
                : List.of(summary.noteId()), summary.documentId() == null ? none : List.of(summary.documentId()))) {
            if (draft.getApprovedAt() != null || draft.getKind() != TransferNoteKind.REVERSAL) {
                continue;
            }
            Map<String, BigDecimal> present = new HashMap<>();
            for (TransferNoteLine line : lines.findByNoteIdOrderByPosition(draft.getId())) {
                if (line.getQuantity() != null && line.getRemovedAt() == null) {
                    present.put(line.getSourceItm8() != null ? "+" + line.getSourceItm8() : line.getItm8(),
                            line.getQuantity().stripTrailingZeros());
                }
            }
            if (result == null && present.equals(wanted)) {
                result = draft.getId();
            } else {
                draft.cancel(users.getReferenceById(userId));
            }
        }
        return result;
    }

    private static BigDecimal difference(TransferLedger.Item item) {
        return TransferQuantities.difference(item.received(), item.issued());
    }

    private UUID create(UUID storeId, TransferLedger.Movement movement, List<TransferLedger.Item> changed,
            UUID userId) {
        TransferMovement summary = movement.summary();
        TransferNote note = TransferNote.reversal(storeId, summary.noteId(), summary.noteId() == null
                ? summary.documentId() : null, summary.number(), users.getReferenceById(userId));
        note.target(summary.toStoreId(), summary.toStore());
        UUID id = notes.saveAndFlush(note).getId();
        List<TransferLedger.Item> outside = changed.stream().filter(TransferDifferenceService::outside).toList();
        Map<String, TransferOwnArticles.Match> matched = own.match(storeId, outside);
        List<Product> known = Stream.concat(products.findByStoreIdAndItm8In(storeId, changed.stream()
                        .filter(item -> !outside(item)).map(TransferLedger.Item::itm8).toList()).stream(),
                matched.values().stream().map(TransferOwnArticles.Match::product).filter(Objects::nonNull)).toList();
        Map<String, TransferArticles.Article> priced = articles.withPrices(storeId, known);
        int position = 0;
        for (TransferLedger.Item item : changed) {
            TransferNoteLine line = new TransferNoteLine(id, ++position, outside(item) ? TransferLineSource.ADDED
                    : TransferLineSource.CORRECTION, item.issued(), difference(item), item.name(), null);
            if (outside(item)) {
                line.sourceArticle(item.itm8(), item.ean());
                TransferOwnArticles.Match match = matched.get(item.key());
                if (match.product() != null) {
                    service.set(line, priced.get(match.product().getItm8()));
                } else {
                    line.candidates(json.writeValueAsString(match.candidates().stream().map(mapper::toCandidate)
                            .toList()));
                }
            } else {
                issued(line, item, priced.get(item.itm8()));
            }
            lines.save(line);
        }
        lines.flush();
        return id;
    }

    /** Kod z pierwotnej MM: artykuł mógł od tego czasu dostać inny kod główny. */
    private static void issued(TransferNoteLine line, TransferLedger.Item item, TransferArticles.Article article) {
        String ean = item.ean() != null && !item.ean().isBlank() ? item.ean()
                : article == null ? null : article.product().getEan();
        if (ean == null || ean.isBlank()) {
            throw ApiException.conflict("Artykuł " + item.name() + " nie ma EAN-u, popraw go w Mercalys");
        }
        line.article(item.itm8(), ean, item.name(), item.brand(), article == null ? item.unit() : article.unit(),
                article == null ? null : article.unitNet(), article == null ? null : article.vatPercent());
    }

    private static boolean outside(TransferLedger.Item item) {
        return item.key().startsWith("+");
    }

    /** „Nie zgadzam się”: magazynier sklepu przyjmującego liczy towar jeszcze raz. */
    public TransferMovement dispute(UUID storeId, UUID noteId, UUID documentId, String description, UUID userId) {
        TransferMovement result = transaction.execute(status -> {
            TransferMovement seen = ledger.find(storeId, noteId, documentId, null).summary();
            Stream.of(seen.fromStoreId(), seen.toStoreId()).distinct().sorted().forEach(service::lock);
            TransferMovement summary = ledger.find(storeId, noteId, documentId, null).summary();
            requireDifference(summary);
            if (summary.outside()) {
                throw ApiException.conflict("Tę MM przyjęto prosto w Mercalys, więc nie ma czego przeliczyć w aplikacji");
            }
            if (summary.dispute() != null && summary.dispute().outcome() == TransferDispute.Outcome.CONFIRMED) {
                throw ApiException.conflict(summary.toStore() + " przeliczył już ten towar drugi raz i ilości są te "
                        + "same. Wprowadź poprawki albo wyjaśnijcie to z kierownikiem");
            }
            disputes.saveAndFlush(new TransferDispute(summary.noteId(), summary.noteId() == null
                    ? summary.documentId() : null, storeId, description.strip(), users.getReferenceById(userId)));
            return ledger.find(storeId, noteId, documentId, null).summary();
        });
        UUID subject = result.noteId() != null ? result.noteId() : result.documentId();
        transaction.executeWithoutResult(status -> notices.send(result.toStoreId(),
                TransferNotices.Audience.COUNTING, subject, "MM do ponownego przeliczenia",
                result.number() + " od " + result.fromStore() + ": " + description.strip()));
        notices.changed(result.fromStoreId());
        return result;
    }
}
