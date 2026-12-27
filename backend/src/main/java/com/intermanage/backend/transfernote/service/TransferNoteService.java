package com.intermanage.backend.transfernote.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.agent.service.ProtocolMacroService;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.ProtoFile;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.component.XlsxWriter;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.component.InvoiceXml;
import com.intermanage.backend.dataentry.dto.ProtocolRequest;
import com.intermanage.backend.dataentry.service.DataEntryProtocolService;
import com.intermanage.backend.deliorder.entity.DeliOrder;
import com.intermanage.backend.deliorder.entity.DeliOrderItem;
import com.intermanage.backend.deliorder.repository.DeliOrderRepository;
import com.intermanage.backend.deliorder.service.DeliOrderService;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.store.component.SameCompany;
import com.intermanage.backend.store.entity.ProtocolKind;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.store.service.StoreFileQueueService;
import com.intermanage.backend.transfernote.component.NameSimilarity;
import com.intermanage.backend.transfernote.component.TransferArticles;
import com.intermanage.backend.transfernote.component.TransferLedger;
import com.intermanage.backend.transfernote.component.TransferNotePdf;
import com.intermanage.backend.transfernote.component.TransferNoteStates;
import com.intermanage.backend.transfernote.component.TransferStores;
import com.intermanage.backend.transfernote.dto.TransferNoteRequests;
import com.intermanage.backend.transfernote.dto.TransferNoteResponse;
import com.intermanage.backend.transfernote.dto.TransferNoteTargets;
import com.intermanage.backend.transfernote.entity.TransferLineSource;
import com.intermanage.backend.transfernote.entity.TransferNote;
import com.intermanage.backend.transfernote.entity.TransferNoteKind;
import com.intermanage.backend.transfernote.entity.TransferNoteLine;
import com.intermanage.backend.transfernote.mapper.TransferNoteMapper;
import com.intermanage.backend.transfernote.repository.TransferNoteLineRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteRepository;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * MM przygotowana w aplikacji: szkic (ze skanu formularza, z kodów od osoby, przyjęcie towaru z innego sklepu albo
 * wycofanie wcześniejszej MM), poprawki
 * szkicu i „Utwórz MM”: plik protokołu do folderu sklepu, makro, które wczytuje go w Mercalys i drukuje, oraz
 * realizacja zamówienia garmażu.
 */
@Service
public class TransferNoteService {

    private static final Logger log = LoggerFactory.getLogger(TransferNoteService.class);
    static final String TOPIC = "transfer-notes";
    private static final int ORDERS_LIMIT = 200;
    private static final int TARGET_ORDERS = 40;
    private static final TypeReference<List<TransferNoteResponse.Candidate>> CANDIDATES = new TypeReference<>() {
    };
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d.MM.yyyy");

    private final TransferNoteRepository notes;
    private final TransferNoteLineRepository lines;
    private final TransferArticles articles;
    private final ProductRepository products;
    private final DeliOrderRepository orders;
    private final DeliOrderService deliOrders;
    private final StoreRepository stores;
    private final TransferStores transferStores;
    private final SameCompany sameCompany;
    private final TransferLedger ledger;
    private final TransferNoteStates states;
    private final AppUserRepository users;
    private final DataEntryProtocolService protocolFiles;
    private final StoreFileQueueService fileQueue;
    private final ProtocolMacroService protocolMacros;
    private final AgentMacroService macros;
    private final TransferNoteMapper mapper;
    private final XlsxWriter xlsx;
    private final TransferNotePdf pdf;
    private final LiveEvents live;
    private final JsonMapper json;
    private final TransactionTemplate transaction;

    public TransferNoteService(TransferNoteRepository notes, TransferNoteLineRepository lines,
            TransferArticles articles, ProductRepository products, DeliOrderRepository orders,
            DeliOrderService deliOrders, StoreRepository stores, TransferStores transferStores,
            SameCompany sameCompany, TransferLedger ledger, TransferNoteStates states, AppUserRepository users, DataEntryProtocolService protocolFiles, StoreFileQueueService fileQueue,
            ProtocolMacroService protocolMacros, AgentMacroService macros, TransferNoteMapper mapper,
            XlsxWriter xlsx, TransferNotePdf pdf, LiveEvents live, JsonMapper json,
            TransactionTemplate transaction) {
        this.notes = notes;
        this.lines = lines;
        this.articles = articles;
        this.products = products;
        this.orders = orders;
        this.deliOrders = deliOrders;
        this.stores = stores;
        this.transferStores = transferStores;
        this.sameCompany = sameCompany;
        this.ledger = ledger;
        this.states = states;
        this.users = users;
        this.protocolFiles = protocolFiles;
        this.fileQueue = fileQueue;
        this.protocolMacros = protocolMacros;
        this.macros = macros;
        this.mapper = mapper;
        this.xlsx = xlsx;
        this.pdf = pdf;
        this.live = live;
        this.json = json;
        this.transaction = transaction;
    }

    public static boolean seesOrders(AppUserPrincipal principal) {
        return principal.isOwner() || principal.has("DELI_ORDERS:VIEW");
    }

    private static boolean editsOrders(AppUserPrincipal principal) {
        return principal.isOwner() || principal.has("DELI_ORDERS:EDIT");
    }

    public TransferNoteResponse get(UUID storeId, UUID id) {
        return transaction.execute(status -> response(load(storeId, id)));
    }

    /** MM o podanych id w ich kolejności; nieznane pomija. */
    public List<TransferNoteResponse> all(UUID storeId, Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return transaction.execute(status -> {
            Map<UUID, TransferNote> found = notes.findByStoreIdAndIdIn(storeId, ids).stream()
                    .collect(Collectors.toMap(TransferNote::getId, note -> note));
            return ids.stream().map(found::get).filter(note -> note != null).map(this::response).toList();
        });
    }

    // --- szkic ---

    /** Nowa MM bez formularza: sama lista kodów od osoby. {@code received}: towar przyjechał do tego sklepu. */
    public UUID create(UUID storeId, UUID userId, boolean received) {
        return transaction.execute(status -> notes.saveAndFlush(received
                ? TransferNote.receipt(storeId, users.getReferenceById(userId))
                : new TransferNote(storeId, users.getReferenceById(userId))).getId());
    }

    /**
     * Przyjąć towar może też osoba od Dokumentów; wydanie i poprawki zostają dla Wprowadzania danych i Zamówienia
     * garmażu.
     */
    public void requireAccess(UUID storeId, UUID id, AppUserPrincipal principal, String level) {
        if (principal.isOwner() || principal.has("DATA_ENTRY:" + level) || principal.has("DELI_ORDERS:" + level)) {
            return;
        }
        if (transaction.execute(status -> load(storeId, id).getKind()) != TransferNoteKind.RECEIPT) {
            throw ApiException.forbidden("Wydanie MM wymaga dostępu do Wprowadzania danych albo Zamówienia garmażu");
        }
    }

    /**
     * Dopisuje artykuły do szkicu. Artykuł, który już w nim jest, dostaje podaną ilość (nie sumę), żeby powtórzona
     * prośba niczego nie podwoiła.
     */
    public TransferNoteResponse add(UUID storeId, UUID id, List<TransferNoteRequests.AddLines.Item> items) {
        return changed(storeId, id, note -> {
            List<TransferNoteLine> found = new ArrayList<>(lines.findByNoteIdOrderByPosition(id));
            for (TransferNoteRequests.AddLines.Item item : items) {
                put(note, found, articles.byCode(storeId, item.code()), quantity(note, item.quantity()), null);
            }
        });
    }

    private void put(TransferNote note, List<TransferNoteLine> found, TransferArticles.Article article,
            BigDecimal quantity, String readName) {
        TransferNoteLine line = found.stream()
                .filter(one -> article.product().getItm8().equals(one.getItm8())).findFirst().orElse(null);
        if (line == null) {
            line = new TransferNoteLine(note.getId(), nextPosition(found), TransferLineSource.ADDED, null, quantity,
                    readName, null);
            set(line, article);
            found.add(line);
            if (note.getDeliOrderId() != null) {
                attachItems(note.getDeliOrderId(), found);
            }
        }
        line.quantity(quantity);
        line.removed(false);
        lines.save(line);
    }

    /**
     * Dopisuje towar podany nazwą. Artykuł jest pewny tylko, gdy dokładnie jeden ma te same słowa w nazwie; inaczej
     * powstaje pozycja z podobnymi artykułami do wyboru. Ta sama nazwa drugi raz zmienia ilość.
     */
    public TransferNoteResponse addNamed(UUID storeId, UUID id, String name, BigDecimal wanted) {
        return changed(storeId, id, note -> {
            if (note.getKind() == TransferNoteKind.REVERSAL) {
                throw ApiException.conflict("Do wycofania MM nie dopisuje się towarów");
            }
            BigDecimal quantity = quantity(note, wanted);
            List<TransferNoteLine> found = new ArrayList<>(lines.findByNoteIdOrderByPosition(id));
            TransferNoteLine repeated = found.stream()
                    .filter(line -> NameSimilarity.same(name, line.getReadName())).findFirst().orElse(null);
            if (repeated != null) {
                repeated.quantity(quantity);
                repeated.removed(false);
                return;
            }
            List<Product> similar = articles.similar(storeId, name, List.of());
            List<Product> same = similar.stream()
                    .filter(product -> NameSimilarity.same(name, product.getName())).toList();
            if (same.size() == 1) {
                Product product = same.getFirst();
                put(note, found, articles.withPrices(storeId, same).get(product.getItm8()), quantity, name);
                return;
            }
            TransferNoteLine line = new TransferNoteLine(id, nextPosition(found), TransferLineSource.ADDED, null,
                    quantity, name, null);
            line.candidates(json.writeValueAsString(similar.stream().map(mapper::toCandidate).toList()));
            lines.save(line);
        });
    }

    /** Zmiana linii szkicu: wybrany artykuł, ilość, usunięcie albo przywrócenie. */
    public TransferNoteResponse change(UUID storeId, UUID id, UUID lineId, TransferNoteRequests.ChangeLine request) {
        return changed(storeId, id, note -> {
            TransferNoteLine line = lines.findById(lineId).filter(found -> found.getNoteId().equals(id))
                    .orElseThrow(() -> ApiException.notFound("Nie ma takiej pozycji MM"));
            if (request.code() != null) {
                if (line.getSource() == TransferLineSource.CORRECTION) {
                    throw ApiException.conflict("Przy wycofaniu MM artykułu nie można zmienić");
                }
                set(line, articles.byCode(storeId, request.code()));
                line.orderItem(null, line.getOrderItemId() == null ? line.getOrderedQuantity() : null);
                if (note.getDeliOrderId() != null) {
                    attachItems(note.getDeliOrderId(), lines.findByNoteIdOrderByPosition(id));
                }
            }
            if (request.quantity() != null) {
                // Zero przy szkicu znaczy „nie pojechało”; przy wycofaniu „bez zmian”.
                line.quantity(request.quantity().signum() == 0 ? BigDecimal.ZERO : quantity(note, line, request));
            }
            if (request.removed() != null) {
                line.removed(request.removed());
            }
        });
    }

    private static BigDecimal quantity(TransferNote note, TransferNoteLine line,
            TransferNoteRequests.ChangeLine request) {
        BigDecimal value = quantity(note, request.quantity());
        if (line.getSource() == TransferLineSource.CORRECTION && line.getOrderedQuantity() != null
                && line.getOrderedQuantity().add(value).signum() < 0) {
            throw ApiException.badRequest("Na MM było " + plain(line.getOrderedQuantity())
                    + ", więcej nie da się wycofać");
        }
        return value;
    }

    private static BigDecimal quantity(TransferNote note, BigDecimal value) {
        if (value.signum() == 0 || value.signum() < 0 && note.getKind() != TransferNoteKind.REVERSAL) {
            throw ApiException.badRequest("Ilość musi być większa od zera");
        }
        return value;
    }

    /** Dla kogo jest MM: zamówienie garmażu (sklep z zamówienia) albo sam sklep firmy ({@link TransferStores}). */
    public TransferNoteResponse target(UUID storeId, UUID id, TransferNoteRequests.ChangeTarget request,
            AppUserPrincipal principal) {
        return changed(storeId, id, note -> {
            if (note.getKind() == TransferNoteKind.REVERSAL) {
                throw ApiException.conflict("Wycofanie dotyczy sklepu z pierwotnej MM");
            }
            if (note.getKind() == TransferNoteKind.RECEIPT) {
                if (request.orderId() != null) {
                    throw ApiException.badRequest("Przyjęcie nie realizuje zamówienia: wybierz sklep, od którego jest "
                            + "towar");
                }
                if (note.getSourceNoteId() != null || note.getSourceDocumentId() != null) {
                    if (request.storeId() != null && request.storeId().equals(note.getTargetStoreId())) {
                        return;
                    }
                    throw ApiException.conflict("To przyjęcie jest połączone z MM " + note.getSourceNumber()
                            + ". Najpierw je odłącz");
                }
            }
            if (request.orderId() != null) {
                if (!seesOrders(principal)) {
                    throw ApiException.forbidden("Brak dostępu do zamówień garmażu");
                }
                assignOrder(note, incoming(storeId, request.orderId()));
                return;
            }
            detachItems(id);
            note.order(null, null);
            if (request.storeId() == null) {
                note.target(null, null);
                return;
            }
            Store store = transferStores.allowed(storeId).stream()
                    .filter(found -> found.getId().equals(request.storeId())).findFirst()
                    .orElseThrow(() -> {
                        String problem = sameCompany.problem(storeId, request.storeId());
                        return ApiException.badRequest(problem == null ? "Tego sklepu nie można wybrać" : problem);
                    });
            note.target(store.getId(), label(store));
        });
    }

    /** Podpina zamówienie i łączy linie szkicu z jego pozycjami. */
    void assignOrder(TransferNote note, DeliOrder order) {
        sameCompany.require(note.getStoreId(), order.getStore().getId());
        note.order(order.getId(), order.getDeliveryDate());
        note.target(order.getStore().getId(), label(order.getStore()));
        detachItems(note.getId());
        attachItems(order.getId(), lines.findByNoteIdOrderByPosition(note.getId()));
    }

    private void detachItems(UUID noteId) {
        lines.findByNoteIdOrderByPosition(noteId).stream().filter(line -> line.getOrderItemId() != null)
                .forEach(line -> line.orderItem(null, line.getOrderedQuantity()));
    }

    /** Linie bez pozycji zamówienia dostają wolną pozycję z tym samym artykułem. */
    private void attachItems(UUID orderId, List<TransferNoteLine> found) {
        DeliOrder order = orders.findById(orderId).orElse(null);
        if (order == null) {
            return;
        }
        Set<UUID> used = found.stream().map(TransferNoteLine::getOrderItemId).filter(item -> item != null)
                .collect(Collectors.toCollection(HashSet::new));
        for (TransferNoteLine line : found) {
            if (line.getOrderItemId() != null || line.getItm8() == null) {
                continue;
            }
            order.getItems().stream()
                    .filter(item -> item.getProduct().getItm8().equals(line.getItm8()) && !used.contains(item.getId()))
                    .findFirst().ifPresent(item -> {
                        used.add(item.getId());
                        line.orderItem(item.getId(), item.getOrderedQuantity());
                    });
        }
    }

    static String label(Store store) {
        return TransferLedger.label(store);
    }

    void set(TransferNoteLine line, TransferArticles.Article article) {
        Product product = article.product();
        line.article(product.getItm8(), product.getEan(), product.getName(), article.unit(), article.unitNet(),
                article.vatPercent());
    }

    static int nextPosition(List<TransferNoteLine> found) {
        return found.stream().mapToInt(TransferNoteLine::getPosition).max().orElse(0) + 1;
    }

    /** Zamówienia, z których może być MM (od najnowszych dostaw, otwarte najpierw), i sklepy firmy. */
    public TransferNoteTargets targets(UUID storeId, AppUserPrincipal principal) {
        return transaction.execute(status -> {
            List<Store> allowed = transferStores.allowed(storeId);
            Set<UUID> ids = allowed.stream().map(Store::getId).collect(Collectors.toSet());
            return new TransferNoteTargets(
                    seesOrders(principal) ? openFirst(incomingOrders(storeId)).stream()
                            .filter(order -> ids.contains(order.getStore().getId())).limit(TARGET_ORDERS)
                            .map(mapper::toOrder).toList() : List.of(),
                    allowed.stream().map(mapper::toStore).toList());
        });
    }

    /** Zamówienia do sklepu bez wycofanych przez zamawiającego. */
    List<DeliOrder> incomingOrders(UUID storeId) {
        return orders.findIncoming(storeId, Limit.of(ORDERS_LIMIT)).stream()
                .filter(order -> order.getStoreDeletedAt() == null).toList();
    }

    static List<DeliOrder> openFirst(List<DeliOrder> found) {
        return found.stream().sorted(Comparator.comparing((DeliOrder order) -> !order.getStatus().isOpen())
                .thenComparing(DeliOrder::getDeliveryDate, Comparator.reverseOrder())).toList();
    }

    private DeliOrder incoming(UUID storeId, UUID orderId) {
        return orders.findById(orderId).filter(order -> order.getFormStore().getId().equals(storeId))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono zamówienia"));
    }

    private TransferNoteResponse changed(UUID storeId, UUID id, java.util.function.Consumer<TransferNote> change) {
        transaction.executeWithoutResult(status -> {
            lock(storeId);
            TransferNote note = load(storeId, id);
            requireDraft(note);
            change.accept(note);
        });
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    private static void requireDraft(TransferNote note) {
        if (note.getApprovedAt() != null) {
            throw ApiException.conflict("Ta MM jest już utworzona. Zmień ją przez „Wycofaj / popraw MM”");
        }
        if (note.getCancelledAt() != null) {
            throw ApiException.conflict("Ten szkic MM jest odrzucony. Najpierw go przywróć");
        }
    }

    // --- utworzenie ---

    /**
     * „Utwórz MM”: plik do folderu protokołów, realizacja zamówienia i makro w Mercalys z wydrukiem. Makro, które nie
     * ruszy, zostawia powód i „Ponów”.
     */
    public TransferNoteResponse approve(UUID storeId, UUID id, int copies, AppUserPrincipal principal) {
        transaction.executeWithoutResult(status -> {
            lock(storeId);
            TransferNote note = load(storeId, id);
            requireDraft(note);
            boolean received = note.getKind() == TransferNoteKind.RECEIPT;
            if (note.getKind() != TransferNoteKind.REVERSAL && note.getTargetStoreId() == null) {
                throw ApiException.conflict(received ? "Najpierw wybierz sklep, od którego jest towar"
                        : "Najpierw wybierz sklep, dla którego jest MM");
            }
            // MM, którą drugi sklep już wydał, trzeba móc przyjąć, choćby NIP zmienił się po drodze.
            if (note.getKind() == TransferNoteKind.ISSUE
                    || received && note.getSourceNoteId() == null && note.getSourceDocumentId() == null) {
                sameCompany.require(storeId, note.getTargetStoreId());
            }
            List<TransferNoteLine> found = counted(id);
            long unknown = found.stream().filter(line -> line.getItm8() == null).count();
            if (unknown > 0) {
                throw ApiException.conflict("Najpierw wybierz artykuł przy nierozpoznanych pozycjach (" + unknown
                        + ") albo je usuń");
            }
            List<FileLine> content = merged(found);
            if (content.isEmpty()) {
                throw ApiException.badRequest("MM nie ma pozycji z ilością");
            }
            requireStillThere(note, found);
            requireStillWaiting(note, found);
            DataEntryProtocolService.ProtocolFile file = protocolFiles.generate(storeId, ProtocolKind.TRANSFER,
                    new ProtocolRequest(content.stream()
                            .map(line -> new ProtocolRequest.Line(line.ean(), signed(note, line))).toList()),
                    principal.getUsername());
            fileQueue.add(storeId, DefaultFolders.PROTO, "Protokół", null, null, file.fileName(), file.content(),
                    principal.getId());
            note.approve(file.fileName(), copies, users.getReferenceById(principal.getId()));
        });
        fulfillOrder(storeId, id, principal);
        send(storeId, id, principal.getId());
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /** Dwa szkice wycofania tej samej MM nie mogą razem zdjąć więcej, niż na niej było. */
    private void requireStillThere(TransferNote note, List<TransferNoteLine> found) {
        if (note.getKind() != TransferNoteKind.REVERSAL) {
            return;
        }
        List<UUID> later = notes.findReversals(note.getStoreId(), note.getSourceNoteId(), note.getSourceDocumentId())
                .stream().filter(other -> other.getApprovedAt().isAfter(note.getCreatedAt()))
                .map(TransferNote::getId).toList();
        Set<String> changedLater = lines.findByNoteIdIn(later).stream().filter(TransferNoteLine::counts)
                .map(TransferNoteLine::getItm8).collect(Collectors.toSet());
        found.stream().filter(line -> changedLater.contains(line.getItm8())).findFirst().ifPresent(line -> {
            throw ApiException.conflict("Po zrobieniu tego szkicu ktoś już poprawił na tej MM artykuł "
                    + line.getName() + ". Odrzuć szkic i wybierz MM jeszcze raz");
        });
    }

    /** Przyjęcie liczyło od tego, co zostało na MM: w międzyczasie ktoś mógł ją przyjąć albo wydający poprawić. */
    private void requireStillWaiting(TransferNote note, List<TransferNoteLine> found) {
        if (note.getKind() != TransferNoteKind.RECEIPT
                || note.getSourceNoteId() == null && note.getSourceDocumentId() == null) {
            return;
        }
        Map<String, BigDecimal> left = ledger.find(note.getStoreId(), note.getSourceNoteId(),
                        note.getSourceDocumentId(), null).items().stream()
                .collect(Collectors.toMap(TransferLedger.Item::itm8, TransferLedger.Item::left, (a, b) -> a));
        found.stream().filter(line -> line.getSourceItm8() != null && line.getOrderedQuantity() != null
                && left.getOrDefault(line.getSourceItm8(), BigDecimal.ZERO)
                        .compareTo(line.getOrderedQuantity()) != 0)
                .findFirst().ifPresent(line -> {
                    throw ApiException.conflict("MM zmieniła się po otwarciu tego szkicu: " + line.getName()
                            + " ma do przyjęcia " + plain(left.getOrDefault(line.getSourceItm8(), BigDecimal.ZERO))
                            + ". Odrzuć szkic i kliknij „Przyjmij MM” jeszcze raz");
                });
    }

    /** Protokół MM na plus zdejmuje towar ze stanu, więc przyjęcie idzie do pliku na minusie. */
    private static BigDecimal signed(TransferNote note, FileLine line) {
        return note.getKind() == TransferNoteKind.RECEIPT ? line.quantity().negate() : line.quantity();
    }

    private List<TransferNoteLine> counted(UUID id) {
        return lines.findByNoteIdOrderByPosition(id).stream().filter(TransferNoteLine::counts).toList();
    }

    record FileLine(String ean, String itm8, String name, String unit, BigDecimal quantity, BigDecimal unitNet,
            BigDecimal vatPercent) {
    }

    /** Jeden wiersz na artykuł: ten sam towar z dwóch kategorii formularza sumuje się. */
    private static List<FileLine> merged(List<TransferNoteLine> found) {
        Map<String, FileLine> result = new LinkedHashMap<>();
        for (TransferNoteLine line : found) {
            result.merge(line.getItm8(), new FileLine(line.getEan(), line.getItm8(), line.getName(), line.getUnit(),
                    line.getQuantity(), line.getUnitNet(), line.getVatPercent()),
                    (a, b) -> new FileLine(a.ean(), a.itm8(), a.name(), a.unit(), a.quantity().add(b.quantity()),
                            a.unitNet(), a.vatPercent()));
        }
        return result.values().stream().filter(line -> line.quantity().signum() != 0).toList();
    }

    /** Ilości z MM trafiają do zamówienia; bez prawa do zamówień albo przy błędzie zostaje powód, a MM powstaje. */
    private void fulfillOrder(UUID storeId, UUID id, AppUserPrincipal principal) {
        String message;
        try {
            message = transaction.execute(status -> {
                TransferNote note = load(storeId, id);
                if (note.getKind() != TransferNoteKind.ISSUE || note.getDeliOrderId() == null) {
                    return null;
                }
                if (!editsOrders(principal)) {
                    return "Zamówienie oznaczy jako zrealizowane osoba z edycją Zamówienia garmażu";
                }
                Map<UUID, BigDecimal> quantities = new LinkedHashMap<>();
                Map<String, BigDecimal> extras = new LinkedHashMap<>();
                for (TransferNoteLine line : lines.findByNoteIdOrderByPosition(id)) {
                    BigDecimal quantity = line.counts() ? line.getQuantity() : BigDecimal.ZERO;
                    if (line.getOrderItemId() != null) {
                        quantities.put(line.getOrderItemId(), quantity);
                    } else if (line.counts()) {
                        extras.merge(line.getItm8(), quantity, BigDecimal::add);
                    }
                }
                return deliOrders.fulfillFromTransfer(storeId, note.getDeliOrderId(), quantities, extras,
                        principal.getId());
            });
        } catch (ApiException e) {
            message = "Zamówienie zostało bez zmian: " + e.getMessage();
        } catch (RuntimeException e) {
            log.warn("Realizacja zamówienia z MM {}", id, e);
            message = "Zamówienie zostało bez zmian, oznacz je jako zrealizowane ręcznie";
        }
        String saved = message;
        transaction.executeWithoutResult(status -> load(storeId, id).orderMessage(saved));
    }

    private void send(UUID storeId, UUID id, UUID userId) {
        try {
            transaction.executeWithoutResult(status -> start(storeId, id, userId));
        } catch (ApiException e) {
            transaction.executeWithoutResult(status -> load(storeId, id).failed(e.getMessage()));
        } catch (RuntimeException e) {
            log.warn("Makro MM {}", id, e);
            transaction.executeWithoutResult(status -> load(storeId, id).failed("Nie udało się zlecić makra"));
        }
    }

    private void start(UUID storeId, UUID id, UUID userId) {
        lock(storeId);
        TransferNote note = load(storeId, id);
        AgentMacroApi.Job previous = states.job(note);
        if (previous != null && previous.finishedAt() == null) {
            return;
        }
        // Zlecenie anulowane przed startem wraca do kolejki; drugie obok niego mogłoby wprowadzić MM dwa razy.
        AgentMacroApi.Job job = previous != null && previous.status().equals(AgentMacroStatus.CANCELLED.name())
                && previous.startedAt() == null ? macros.restore(storeId, previous.id())
                        : protocolMacros.run(storeId, new AgentMacroApi.ProtocolRequest(note.getFileName(),
                                note.getCopies(), null), userId);
        note.sent(job.id());
        notes.flush();
    }

    public TransferNoteResponse retry(UUID storeId, UUID id, UUID userId) {
        if (!get(storeId, id).status().equals("FAILED")) {
            throw ApiException.conflict("Ta MM nie czeka na ponowienie");
        }
        send(storeId, id, userId);
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /** Odrzucenie szkicu albo anulowanie MM, której makro nie ruszyło lub stanęło (znacznik). */
    public TransferNoteResponse cancel(UUID storeId, UUID id, UUID userId) {
        transaction.executeWithoutResult(transactionStatus -> {
            lock(storeId);
            TransferNote note = load(storeId, id);
            switch (status(note)) {
                case "CANCELLED" -> {
                    return;
                }
                case "RUNNING" -> throw ApiException.conflict("Makro już działa na komputerze sklepu. Zatrzymać je "
                        + "można tylko tam (Esc).");
                case "DONE" -> throw ApiException.conflict("Ta MM jest już w Mercalys. Wycofaj ją przez „Wycofaj / "
                        + "popraw MM”");
                case "WAITING" -> {
                    if (note.getMacroJobId() != null) {
                        macros.cancel(storeId, note.getMacroJobId(), userId);
                    }
                }
                default -> {
                }
            }
            note.cancel(users.getReferenceById(userId));
        });
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /** „Przywróć”: szkic wraca do edycji, utworzona MM czeka na „Ponów”. */
    public TransferNoteResponse restore(UUID storeId, UUID id) {
        transaction.executeWithoutResult(status -> {
            TransferNote note = load(storeId, id);
            if (note.getCancelledAt() != null) {
                note.restore();
                if (note.getApprovedAt() != null) {
                    note.failed("MM przywrócona: kliknij „Ponów”");
                }
            }
        });
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    // --- pliki ---

    public record ExportFile(String fileName, String contentType, byte[] content) {
    }

    /**
     * Utworzona MM do pobrania: {@code proto} (protokół Mercalys), {@code pdf} do druku, {@code xlsx}
     * albo {@code xml} dla innego sklepu.
     */
    public ExportFile export(UUID storeId, UUID id, String format) {
        return transaction.execute(status -> {
            TransferNote note = load(storeId, id);
            if (note.getApprovedAt() == null) {
                throw ApiException.conflict("Pliki będą do pobrania po utworzeniu MM");
            }
            List<FileLine> content = merged(counted(id));
            Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
            String number = number(note);
            String name = ("MM_" + store.getNumber() + "_" + number).replaceAll("[^A-Za-z0-9_-]+", "-");
            return switch (format) {
                case "proto" -> new ExportFile(note.getFileName(), ProtoFile.CONTENT_TYPE, ProtoFile.content(content
                        .stream().map(line -> new ProtoFile.Line(line.ean(), signed(note, line))).toList(), true));
                case "pdf" -> new ExportFile(name + ".pdf", "application/pdf", pdf.pdf(new TransferNotePdf.Print(
                        switch (note.getKind()) {
                            case ISSUE -> "Ruch międzymagazynowy (MM): wydanie";
                            case RECEIPT -> "Ruch międzymagazynowy (MM): przyjęcie";
                            case REVERSAL -> "Poprawa ruchu międzymagazynowego (MM)";
                        },
                        number, approvedDay(note),
                        note.getKind() == TransferNoteKind.RECEIPT ? note.getTargetName() : label(store),
                        note.getKind() == TransferNoteKind.RECEIPT ? label(store) : note.getTargetName(),
                        status(note).equals("CANCELLED"),
                        content.stream().map(line -> new TransferNotePdf.Line(line.name(), line.ean(), line.itm8(),
                                line.quantity(), line.unitNet())).toList())));
                case "xlsx" -> new ExportFile(name + ".xlsx",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx(content));
                case "xml" -> new ExportFile(name + ".xml", "application/xml", InvoiceXml.write(
                        new InvoiceXml.Header(number, approvedDay(note), store.getName(), targetNumber(note),
                                store.getNip()),
                        content.stream().map(line -> new InvoiceXml.Line(line.name(), line.ean(), line.unitNet(),
                                line.vatPercent(), line.quantity())).toList()));
                default -> throw ApiException.notFound("Nieznany format pliku: " + format);
            };
        });
    }

    /** Numer dokumentu dla drugiego sklepu: z Mercalys, a do czasu raportu ze znacznika pliku. */
    static String number(TransferNote note) {
        return TransferLedger.number(note);
    }

    static LocalDate approvedDay(TransferNote note) {
        return TransferLedger.approvedDay(note);
    }

    private String targetNumber(TransferNote note) {
        return note.getTargetStoreId() == null ? note.getTargetName()
                : stores.findById(note.getTargetStoreId()).map(Store::getNumber).orElse(note.getTargetName());
    }

    private byte[] xlsx(List<FileLine> content) {
        List<List<Object>> rows = new ArrayList<>();
        for (FileLine line : content) {
            Object value = line.unitNet() == null ? ""
                    : line.unitNet().multiply(line.quantity()).setScale(2, RoundingMode.HALF_UP);
            rows.add(List.of(rows.size() + 1, line.ean(), line.itm8(), text(line.name()), text(line.unit()),
                    line.quantity(), line.unitNet() == null ? "" : line.unitNet(),
                    line.vatPercent() == null ? "" : line.vatPercent(), value));
        }
        return xlsx.write("MM", List.of(new XlsxWriter.Column("Lp.", 6), new XlsxWriter.Column("EAN", 16),
                new XlsxWriter.Column("ITM8", 16), new XlsxWriter.Column("Nazwa", 42),
                new XlsxWriter.Column("Jedn.", 8), new XlsxWriter.Column("Ilość", 11),
                new XlsxWriter.Column("Cena netto", 12), new XlsxWriter.Column("VAT %", 8),
                new XlsxWriter.Column("Wartość netto", 14)), rows);
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    // --- odpowiedź ---

    TransferNoteResponse response(TransferNote note) {
        AgentMacroApi.Job job = states.job(note);
        String status = states.of(note, job);
        List<TransferNoteLine> found = lines.findByNoteIdOrderByPosition(note.getId());
        DeliOrder order = note.getDeliOrderId() == null ? null : orders.findById(note.getDeliOrderId()).orElse(null);
        String failure = !status.equals("FAILED") ? null : note.getFailure() != null ? note.getFailure()
                : job != null && job.message() != null && !job.message().isBlank() ? job.message()
                        : "Makro nie skończyło (protokół w Agencie sklepu)";
        return mapper.toResponse(note, status, failure, order == null ? null : mapper.toOrder(order),
                status.equals("DRAFT") ? warnings(note, order, found) : List.of(),
                found.stream().map(line -> mapper.toLine(line, line.getCandidates() == null ? List.of()
                        : json.readValue(line.getCandidates(), CANDIDATES))).toList(), job);
    }

    private List<String> warnings(TransferNote note, DeliOrder order, List<TransferNoteLine> found) {
        List<String> result = new ArrayList<>();
        if (note.getTargetStoreId() != null && note.getKind() != TransferNoteKind.REVERSAL
                && note.getSourceNoteId() == null && note.getSourceDocumentId() == null) {
            String problem = sameCompany.problem(note.getStoreId(), note.getTargetStoreId());
            if (problem != null) {
                result.add(problem);
            }
        }
        if (note.getKind() != TransferNoteKind.ISSUE || order == null) {
            return result;
        }
        for (TransferNote earlier : notes.findApprovedForOrder(order.getId())) {
            result.add("Do tego zamówienia jest już MM z " + approvedDay(earlier).format(DAY)
                    + ". Sprawdź, czy nie robisz jej drugi raz");
        }
        Set<UUID> present = found.stream().map(TransferNoteLine::getOrderItemId).collect(Collectors.toSet());
        long missing = order.getItems().stream().filter(item -> !present.contains(item.getId())
                && item.getOrderedQuantity().signum() > 0).map(DeliOrderItem::getId).count();
        if (missing > 0 && order.getStatus().isOpen()) {
            result.add("Na skanie nie ma " + missing + " poz. z zamówienia (np. innego działu). Zamówienie zostanie "
                    + "otwarte");
        }
        return result;
    }

    String status(TransferNote note) {
        return states.of(note);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() == AgentMacroKind.PROTOCOL) {
            live.publish(event.storeId(), TOPIC, Map.of());
        }
    }

    /** MM sklepu po kolei: podwójne kliknięcie nie zrobi dwóch plików. */
    void lock(UUID storeId) {
        products.lockForImport("transfer-note:" + storeId);
    }

    TransferNote load(UUID storeId, UUID id) {
        return notes.findByIdAndStoreId(id, storeId).orElseThrow(() -> ApiException.notFound("Nie ma takiej MM"));
    }

    static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    static Instant daysAgo(int days) {
        return LocalDate.now(StoreTime.ZONE).minusDays(days).atStartOfDay(StoreTime.ZONE).toInstant();
    }
}
