package com.intermanage.backend.transfernote.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.entity.ProductCode;
import com.intermanage.backend.product.repository.ProductCodeRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.transfernote.component.TransferArticles;
import com.intermanage.backend.transfernote.component.TransferLedger;
import com.intermanage.backend.transfernote.component.TransferNotices;
import com.intermanage.backend.transfernote.component.TransferOwnArticles;
import com.intermanage.backend.transfernote.dto.TransferCount;
import com.intermanage.backend.transfernote.dto.TransferMovement;
import com.intermanage.backend.transfernote.dto.TransferMovement.Status;
import com.intermanage.backend.transfernote.entity.TransferDispute;
import com.intermanage.backend.transfernote.entity.TransferLineSource;
import com.intermanage.backend.transfernote.entity.TransferNote;
import com.intermanage.backend.transfernote.entity.TransferNoteLine;
import com.intermanage.backend.transfernote.mapper.TransferNoteMapper;
import com.intermanage.backend.transfernote.repository.TransferDisputeRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteLineRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteRepository;

import tools.jackson.databind.json.JsonMapper;

/**
 * „Przyjęcie MM”: magazynier wpisuje, ile towaru naprawdę przyszło, a obok widzi ilość z dokumentu. Zatwierdzone
 * liczenie jest szkicem przyjęcia, który osoba z edycją MM wprowadza do Mercalys. Po sporze liczy się jeszcze raz, a szkic ma
 * wtedy tylko zmiany wobec wcześniejszego przyjęcia.
 */
@Service
public class TransferCountService {

    private final TransferNoteService service;
    private final TransferLedger ledger;
    private final TransferOwnArticles own;
    private final TransferArticles articles;
    private final TransferNoteRepository notes;
    private final TransferNoteLineRepository lines;
    private final TransferDisputeRepository disputes;
    private final ProductRepository products;
    private final ProductCodeRepository codes;
    private final AppUserRepository users;
    private final TransferNotices notices;
    private final TransferNoteMapper mapper;
    private final JsonMapper json;
    private final TransactionTemplate transaction;

    public TransferCountService(TransferNoteService service, TransferLedger ledger, TransferOwnArticles own,
            TransferArticles articles, TransferNoteRepository notes, TransferNoteLineRepository lines,
            TransferDisputeRepository disputes, ProductRepository products, ProductCodeRepository codes,
            AppUserRepository users, TransferNotices notices, TransferNoteMapper mapper, JsonMapper json,
            TransactionTemplate transaction) {
        this.service = service;
        this.ledger = ledger;
        this.own = own;
        this.articles = articles;
        this.notes = notes;
        this.lines = lines;
        this.disputes = disputes;
        this.products = products;
        this.codes = codes;
        this.users = users;
        this.notices = notices;
        this.mapper = mapper;
        this.json = json;
        this.transaction = transaction;
    }

    // --- co jest do policzenia ---

    /** MM do przeliczenia, najdłużej czekająca pierwsza; ponowne liczenia na początku. */
    public List<TransferCount.Task> tasks(UUID storeId) {
        return transaction.execute(status -> {
            LocalDate today = LocalDate.now(StoreTime.ZONE);
            Stream<TransferLedger.Movement> recounts = ledger.between(storeId,
                            today.minusDays(TransferBoardService.OPEN_DAYS), today).stream()
                    .filter(movement -> movement.summary().status() == Status.RECOUNT
                            && storeId.equals(movement.summary().toStoreId()));
            return Stream.concat(recounts, ledger.toCount(storeId).stream()).map(TransferCountService::task).toList();
        });
    }

    private static TransferCount.Task task(TransferLedger.Movement movement) {
        TransferMovement summary = movement.summary();
        boolean recount = summary.status() == Status.RECOUNT;
        return new TransferCount.Task(summary.noteId(), summary.noteId() == null ? summary.documentId() : null,
                summary.number(), summary.date(), summary.fromStore(), items(movement).size(), recount,
                recount ? summary.dispute().description() : null);
    }

    /** Towar wydany albo wcześniej przyjęty; bez pozycji, które sklep wydający wycofał do zera. */
    private static List<TransferLedger.Item> items(TransferLedger.Movement movement) {
        return movement.items().stream().filter(item -> item.issued().signum() > 0 || item.received().signum() > 0)
                .toList();
    }

    public TransferCount.Sheet sheet(UUID storeId, UUID noteId, UUID documentId) {
        return transaction.execute(status -> {
            TransferLedger.Movement movement = toCount(storeId, noteId, documentId);
            List<TransferLedger.Item> items = items(movement);
            Map<String, List<String>> known = items.isEmpty() ? Map.of()
                    : codes.findCurrentByItm8s(movement.summary().fromStoreId(),
                                    items.stream().map(TransferLedger.Item::itm8).distinct().toList()).stream()
                            .collect(Collectors.groupingBy(ProductCode::getItm8,
                                    Collectors.mapping(ProductCode::getEan, Collectors.toList())));
            return new TransferCount.Sheet(task(movement), items.stream()
                    .map(item -> new TransferCount.Item(item.key(), item.ean(), item.name(), item.brand(), item.unit(),
                            Stream.concat(Stream.of(item.ean()), known.getOrDefault(item.itm8(), List.of()).stream())
                                    .filter(Objects::nonNull).distinct().toList(), item.issued())).toList());
        });
    }

    private TransferLedger.Movement toCount(UUID storeId, UUID noteId, UUID documentId) {
        TransferLedger.Movement movement = ledger.find(storeId, noteId, documentId, null);
        TransferMovement summary = movement.summary();
        if (!storeId.equals(summary.toStoreId())) {
            throw ApiException.conflict("Tę MM przyjmuje sklep " + summary.toStore());
        }
        if (summary.status() != Status.WAITING && summary.status() != Status.RECOUNT) {
            throw ApiException.conflict(summary.status() == Status.WITHDRAWN
                    ? summary.fromStore() + " wycofał tę MM, nie trzeba jej liczyć"
                    : "Ta MM jest już przeliczona" + (summary.count() == null ? "" : ": " + summary.count().by()));
        }
        TransferManualService.requireListed(summary);
        return movement;
    }

    // --- zatwierdzenie ---

    private record Counted(BigDecimal quantity, String note) {

        private static final Counted NOTHING = new Counted(BigDecimal.ZERO, null);

        private Counted plus(Counted other) {
            return new Counted(quantity.add(other.quantity()), Stream.of(note, other.note()).filter(Objects::nonNull)
                    .collect(Collectors.collectingAndThen(Collectors.joining("; "),
                            text -> text.isEmpty() ? null : text)));
        }
    }

    /** Telefon wysyła całość naraz; to samo wysłane drugi raz (słaby zasięg) zwraca wcześniejszy wynik. */
    public TransferCount.Result submit(UUID storeId, TransferCount.Submit request, AppUserPrincipal principal) {
        record Saved(TransferCount.Result result, TransferMovement movement, boolean repeated, int missing) {
        }
        Saved saved = transaction.execute(status -> {
            TransferMovement seen = ledger.find(storeId, request.noteId(), request.documentId(), null).summary();
            service.lockAll(seen.fromStoreId(), seen.toStoreId());
            Map<String, Counted> typed = typed(request);
            Map<String, Counted> extras = extras(storeId, request);
            TransferCount.Result repeated = repeated(storeId, request, principal.getId(), typed, extras);
            if (repeated != null) {
                return new Saved(repeated, seen, true, 0);
            }
            TransferLedger.Movement movement = toCount(storeId, request.noteId(), request.documentId());
            requireOther(movement, principal);
            List<TransferLedger.Item> items = items(movement);
            if (!items.stream().map(TransferLedger.Item::key).collect(Collectors.toSet())
                    .containsAll(typed.keySet())) {
                throw ApiException.conflict("Ta MM zmieniła się w trakcie liczenia. Otwórz ją jeszcze raz");
            }
            boolean recount = movement.summary().status() == Status.RECOUNT;
            List<TransferNoteLine> found = lines(storeId, items, typed, extras, recount);
            AppUser user = users.getReferenceById(principal.getId());
            if (recount) {
                boolean same = found.stream().noneMatch(TransferNoteLine::counts);
                TransferDispute dispute = disputes.findById(movement.summary().dispute().id()).orElseThrow();
                dispute.resolve(same ? TransferDispute.Outcome.CONFIRMED : TransferDispute.Outcome.CORRECTED, user);
                disputes.flush();
                if (same) {
                    return new Saved(new TransferCount.Result(null, true), movement.summary(), false, 0);
                }
            }
            TransferMovement summary = movement.summary();
            TransferNote note = TransferNote.receipt(storeId, recount, user);
            note.target(summary.fromStoreId(), summary.fromStore());
            note.source(summary.noteId(), summary.noteId() == null ? summary.documentId() : null, summary.number());
            UUID id = notes.saveAndFlush(note).getId();
            found.forEach(line -> line.note(id));
            lines.saveAllAndFlush(found);
            return new Saved(new TransferCount.Result(id, false), summary, false, (int) found.stream()
                    .filter(line -> line.getCountedQuantity().signum() == 0).count());
        });
        if (!saved.repeated()) {
            transaction.executeWithoutResult(status -> tell(saved.movement(), saved.result(),
                    principal.getId(), saved.missing()));
        }
        return saved.result();
    }

    private void tell(TransferMovement movement, TransferCount.Result result, UUID userId, int missing) {
        UUID subject = movement.noteId() != null ? movement.noteId() : movement.documentId();
        String by = users.findById(userId).map(AppUser::getDisplayName).orElse("Magazynier");
        if (result.confirmed()) {
            notices.send(movement.fromStoreId(), TransferNotices.Audience.OFFICE, subject,
                    "Przeliczenie potwierdzone", movement.toStore() + ": po ponownym przeliczeniu "
                            + TransferLedger.named(movement.number()) + " ilości są te same. Wprowadź poprawki");
            notices.changed(movement.toStoreId());
            return;
        }
        notices.send(movement.toStoreId(), TransferNotices.Audience.OFFICE, subject, "MM do przyjęcia na komputerze",
                TransferLedger.named(movement.number()) + " od " + movement.fromStore() + ". Przeliczenie: " + by
                        + (missing == 0 ? "" : ", pozycji bez towaru: " + missing));
        notices.changed(movement.fromStoreId());
    }

    /** Osoba, która wydała towar, nie może potwierdzić jego przyjęcia w drugim sklepie. */
    private static void requireOther(TransferLedger.Movement movement, AppUserPrincipal principal) {
        if (!principal.administers() && movement.note() != null
                && principal.getId().equals(movement.note().getApprovedById())) {
            throw ApiException.conflict("Tę MM wydała ta sama osoba, więc przeliczyć musi ją ktoś inny");
        }
    }

    private static Map<String, Counted> typed(TransferCount.Submit request) {
        Map<String, Counted> result = new LinkedHashMap<>();
        for (TransferCount.Submit.Line line : request.lines()) {
            Counted one = new Counted(line.quantity() == null ? BigDecimal.ZERO : line.quantity(), text(line.note()));
            if (result.put(line.key(), one) != null) {
                throw ApiException.badRequest("Ta sama pozycja jest wysłana dwa razy");
            }
        }
        return result;
    }

    /** Towar spoza listy po ITM8 tego sklepu; ten sam wpisany dwa razy sumuje się. */
    private Map<String, Counted> extras(UUID storeId, TransferCount.Submit request) {
        Map<String, Counted> result = new LinkedHashMap<>();
        for (TransferCount.Submit.Extra extra : request.extras() == null ? List.<TransferCount.Submit.Extra>of()
                : request.extras()) {
            result.merge(articles.byCode(storeId, extra.code()).product().getItm8(),
                    new Counted(extra.quantity(), text(extra.note())), Counted::plus);
        }
        return result;
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private List<TransferNoteLine> lines(UUID storeId, List<TransferLedger.Item> items, Map<String, Counted> typed,
            Map<String, Counted> extras, boolean recount) {
        Map<String, TransferOwnArticles.Match> matched = own.match(storeId,
                items.stream().filter(item -> !item.key().startsWith("+")).toList());
        // Dopisany towar jest już w kartotece tego sklepu, więc nie trzeba go szukać.
        List<String> added = items.stream().filter(item -> item.key().startsWith("+")).map(TransferLedger.Item::itm8)
                .toList();
        Map<String, Product> known = new HashMap<>();
        matched.values().stream().map(TransferOwnArticles.Match::product).filter(Objects::nonNull)
                .forEach(product -> known.put(product.getItm8(), product));
        products.findByStoreIdAndItm8In(storeId, Stream.concat(added.stream(), extras.keySet().stream()).toList())
                .forEach(product -> known.put(product.getItm8(), product));
        Map<String, TransferArticles.Article> priced = articles.withPrices(storeId, known.values());
        Map<String, Counted> rest = new LinkedHashMap<>(extras);
        List<TransferNoteLine> result = new ArrayList<>();
        for (TransferLedger.Item item : items) {
            boolean outside = item.key().startsWith("+");
            TransferOwnArticles.Match match = outside ? new TransferOwnArticles.Match(known.get(item.itm8()),
                    List.of()) : matched.get(item.key());
            Counted counted = typed.getOrDefault(item.key(), Counted.NOTHING);
            Counted extra = match.product() == null ? null : rest.remove(match.product().getItm8());
            if (extra != null) {
                counted = counted.plus(extra);
            }
            BigDecimal before = recount ? item.received() : item.issued();
            TransferNoteLine line = new TransferNoteLine(null, result.size() + 1, TransferLineSource.TRANSFER, before,
                    recount ? counted.quantity().subtract(before) : counted.quantity(), item.name(), null);
            line.counted(counted.quantity(), counted.note());
            if (!outside) {
                line.sourceArticle(item.itm8(), item.ean());
            }
            if (match.product() != null) {
                service.set(line, priced.get(match.product().getItm8()));
            } else {
                line.candidates(json.writeValueAsString(match.candidates().stream().map(mapper::toCandidate)
                        .toList()));
            }
            result.add(line);
        }
        rest.forEach((itm8, counted) -> {
            TransferArticles.Article article = priced.get(itm8);
            if (article == null) {
                throw ApiException.conflict("Artykułu " + itm8 + " nie ma w kartotece sklepu");
            }
            TransferNoteLine line = new TransferNoteLine(null, result.size() + 1, TransferLineSource.ADDED,
                    BigDecimal.ZERO, counted.quantity(), null, null);
            line.counted(counted.quantity(), counted.note());
            service.set(line, article);
            result.add(line);
        });
        return result;
    }

    /** Wcześniejsze liczenie tej samej osoby z tymi samymi ilościami albo {@code null}. */
    private TransferCount.Result repeated(UUID storeId, TransferCount.Submit request, UUID userId,
            Map<String, Counted> typed, Map<String, Counted> extras) {
        TransferMovement now = ledger.find(storeId, request.noteId(), request.documentId(), null).summary();
        if (now.status() == Status.WAITING || now.status() == Status.RECOUNT) {
            return null;
        }
        List<UUID> none = List.of();
        TransferNote last = notes.findReceipts(now.noteId() == null ? none : List.of(now.noteId()),
                now.documentId() == null ? none : List.of(now.documentId())).stream()
                .filter(note -> note.getStoreId().equals(storeId)).reduce((a, b) -> b).orElse(null);
        if (last == null || last.getCountedBy() == null || !last.getCountedBy().getId().equals(userId)) {
            return null;
        }
        Map<String, BigDecimal> sent = new HashMap<>();
        typed.forEach((key, counted) -> sent.put(key, counted.quantity()));
        Map<String, BigDecimal> kept = new HashMap<>();
        for (TransferNoteLine line : lines.findByNoteIdOrderByPosition(last.getId())) {
            if (line.getCountedQuantity() == null) {
                continue;
            }
            String key = line.getSourceItm8() != null ? line.getSourceItm8() : "+" + line.getItm8();
            Counted extra = line.getItm8() == null ? null : extras.get(line.getItm8());
            if (extra != null) {
                sent.merge(key, extra.quantity(), BigDecimal::add);
            }
            kept.put(key, line.getCountedQuantity());
        }
        return plain(sent).equals(plain(kept)) ? new TransferCount.Result(last.getId(), false) : null;
    }

    private static Map<String, BigDecimal> plain(Map<String, BigDecimal> values) {
        values.values().removeIf(value -> value.signum() == 0);
        values.replaceAll((key, value) -> value.stripTrailingZeros());
        return values;
    }
}
