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
import org.springframework.context.ApplicationEventPublisher;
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
import com.intermanage.backend.auth.entity.AppUser;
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
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.store.component.SameCompany;
import com.intermanage.backend.store.entity.ProtocolKind;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.store.service.StoreFileQueueService;
import com.intermanage.backend.transfernote.component.NameSimilarity;
import com.intermanage.backend.transfernote.component.TransferArticles;
import com.intermanage.backend.transfernote.component.TransferDocuments;
import com.intermanage.backend.transfernote.component.TransferLedger;
import com.intermanage.backend.transfernote.component.TransferNotePdf;
import com.intermanage.backend.transfernote.component.TransferNoteStates;
import com.intermanage.backend.transfernote.component.TransferNotices;
import com.intermanage.backend.transfernote.component.TransferStores;
import com.intermanage.backend.transfernote.dto.TransferMovement;
import com.intermanage.backend.transfernote.dto.TransferNoteRequests;
import com.intermanage.backend.transfernote.dto.TransferNoteResponse;
import com.intermanage.backend.transfernote.dto.TransferNoteTargets;
import com.intermanage.backend.transfernote.entity.TransferDispute;
import com.intermanage.backend.transfernote.entity.TransferLineSource;
import com.intermanage.backend.transfernote.entity.TransferNote;
import com.intermanage.backend.transfernote.entity.TransferNoteKind;
import com.intermanage.backend.transfernote.entity.TransferNoteLine;
import com.intermanage.backend.transfernote.mapper.TransferNoteMapper;
import com.intermanage.backend.transfernote.repository.TransferDisputeRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteLineRepository;
import com.intermanage.backend.transfernote.repository.TransferNoteRepository;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * MM przygotowana w aplikacji: szkic (ze skanu formularza, z kodów od osoby, przyjęcie przeliczone przez magazyniera
 * albo wycofanie wcześniejszej MM), poprawki szkicu i „Utwórz MM”: plik protokołu do folderu sklepu, makro, które
 * wczytuje go w Mercalys i drukuje, oraz realizacja zamówienia garmażu. Wydana MM od razu trafia do drugiego sklepu.
 */
@Service
public class TransferNoteService {

    private static final Logger log = LoggerFactory.getLogger(TransferNoteService.class);
    public static final String TOPIC = "transfer-notes";
    /** Login w nazwie pliku protokołu z kolektora. */
    private static final String COLLECTOR_LOGIN = "kolektor";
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
    private final TransferDocuments documents;
    private final TransferNoteStates states;
    private final TransferDisputeRepository disputes;
    private final TransferNotices notices;
    private final AppUserRepository users;
    private final DataEntryProtocolService protocolFiles;
    private final StoreFileQueueService fileQueue;
    private final ProtocolMacroService protocolMacros;
    private final AgentMacroService macros;
    private final TransferNoteMapper mapper;
    private final XlsxWriter xlsx;
    private final TransferNotePdf pdf;
    private final LiveEvents live;
    private final ApplicationEventPublisher events;
    private final JsonMapper json;
    private final TransactionTemplate transaction;

    public TransferNoteService(TransferNoteRepository notes, TransferNoteLineRepository lines,
            TransferArticles articles, ProductRepository products, DeliOrderRepository orders,
            DeliOrderService deliOrders, StoreRepository stores, TransferStores transferStores,
            SameCompany sameCompany, TransferLedger ledger, TransferDocuments documents, TransferNoteStates states,
            TransferDisputeRepository disputes, TransferNotices notices, AppUserRepository users,
            DataEntryProtocolService protocolFiles, StoreFileQueueService fileQueue,
            ProtocolMacroService protocolMacros, AgentMacroService macros, TransferNoteMapper mapper,
            XlsxWriter xlsx, TransferNotePdf pdf, LiveEvents live, ApplicationEventPublisher events, JsonMapper json,
            TransactionTemplate transaction) {
        this.disputes = disputes;
        this.notices = notices;
        this.events = events;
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
        this.documents = documents;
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

    /** Przyjęcie jest skończone bez makra: na MM nic nie przyszło. */
    public record Settled(UUID noteId) {
    }

    /** Osoba wskazała dokument, którym MM weszła do Mercalys. */
    public record DocumentChosen(UUID storeId, UUID noteId) {
    }

    /** Powstało wydanie do przyjęcia, które drugi sklep ma już w Mercalys. */
    public record IssuedForReceipt(UUID storeId, UUID noteId, UUID receiptId, UUID userId) {
    }

    /** Dokument z Mercalys z tym samym towarem; idzie do osoby w {@code existing} przy błędzie 409. */
    public record Existing(UUID id, String number, LocalDate date) {
    }

    /** Co dalej z zatwierdzoną MM: makro, nic (pusta) albo jest już w Mercalys. */
    private enum Approved {
        SENT, EMPTY, EXISTING
    }

    /** Kto tworzy MM: osoba albo kolektor, na którym nikt się nie loguje ({@code userId} puste). */
    public record Actor(UUID userId, String login, boolean editsOrders) {

        public static Actor of(AppUserPrincipal principal) {
            return new Actor(principal.getId(), principal.getUsername(),
                    principal.isOwner() || principal.has("DELI_ORDERS:EDIT"));
        }

        public static Actor collector() {
            return new Actor(null, COLLECTOR_LOGIN, false);
        }
    }

    private AppUser user(UUID id) {
        return id == null ? null : users.getReferenceById(id);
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

    /** Nowa MM bez formularza: sama lista kodów od osoby. */
    public UUID create(UUID storeId, UUID userId) {
        return transaction.execute(status -> notes.saveAndFlush(new TransferNote(storeId,
                users.getReferenceById(userId))).getId());
    }

    /**
     * Dopisuje artykuły do szkicu. Artykuł, który już w nim jest, dostaje podaną ilość (nie sumę), żeby powtórzona
     * prośba niczego nie podwoiła.
     */
    public TransferNoteResponse add(UUID storeId, UUID id, List<TransferNoteRequests.AddLines.Item> items,
            UUID userId) {
        return changed(storeId, id, note -> {
            List<TransferNoteLine> found = new ArrayList<>(lines.findByNoteIdOrderByPosition(id));
            for (TransferNoteRequests.AddLines.Item item : items) {
                TransferNoteLine line = put(note, found, articles.byCode(storeId, item.code()),
                        quantity(note, item.quantity()), null);
                if (note.getKind() == TransferNoteKind.RECEIPT) {
                    line.changed(user(userId));
                }
            }
        });
    }

    private TransferNoteLine put(TransferNote note, List<TransferNoteLine> found, TransferArticles.Article article,
            BigDecimal quantity, String readName) {
        TransferNoteLine line = found.stream()
                .filter(one -> article.product().getItm8().equals(one.getItm8())).findFirst().orElse(null);
        if (line != null && note.hasSignedLines()) {
            throw ApiException.conflict(article.product().getName() + " jest już na tej MM: zmień ilość przy nim");
        }
        if (line == null) {
            line = new TransferNoteLine(note.getId(), nextPosition(found), TransferLineSource.ADDED,
                    note.getKind() == TransferNoteKind.RECEIPT ? BigDecimal.ZERO : null, quantity, readName, null);
            set(line, article);
            found.add(line);
            if (note.getDeliOrderId() != null) {
                attachItems(note.getDeliOrderId(), found);
            }
        }
        line.quantity(quantity);
        line.removed(false);
        return lines.save(line);
    }

    /**
     * Dopisuje towar podany nazwą. Artykuł jest pewny tylko, gdy dokładnie jeden ma te same słowa w nazwie; inaczej
     * powstaje pozycja z podobnymi artykułami do wyboru. Ta sama nazwa drugi raz zmienia ilość.
     */
    public TransferNoteResponse addNamed(UUID storeId, UUID id, String name, BigDecimal wanted) {
        return changed(storeId, id, note -> {
            if (note.getKind() != TransferNoteKind.ISSUE) {
                throw ApiException.conflict("Towar po nazwie dopisuje się tylko do nowej MM");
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
    public TransferNoteResponse change(UUID storeId, UUID id, UUID lineId, TransferNoteRequests.ChangeLine request,
            UUID userId) {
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
                BigDecimal value = request.quantity().signum() == 0 ? BigDecimal.ZERO : quantity(note, line, request);
                if (note.getKind() == TransferNoteKind.RECEIPT && (line.getQuantity() == null
                        || line.getQuantity().compareTo(value) != 0)) {
                    line.changed(user(userId));
                }
                line.quantity(value);
            }
            if (request.removed() != null) {
                if (line.getSource() == TransferLineSource.TRANSFER && request.removed()) {
                    throw ApiException.badRequest("Pozycji z MM nie usuwa się: wpisz 0, gdy towar nie przyszedł");
                }
                line.removed(request.removed());
            }
        });
    }

    private static BigDecimal quantity(TransferNote note, TransferNoteLine line,
            TransferNoteRequests.ChangeLine request) {
        BigDecimal value = quantity(note, request.quantity());
        if (note.hasSignedLines() && line.getOrderedQuantity() != null
                && line.getOrderedQuantity().add(value).signum() < 0) {
            throw ApiException.badRequest(note.getKind() == TransferNoteKind.RECEIPT ? "Ilość nie może być ujemna"
                    : "Na MM było " + plain(line.getOrderedQuantity()) + ", więcej nie da się wycofać");
        }
        return value;
    }

    private static BigDecimal quantity(TransferNote note, BigDecimal value) {
        if (value.signum() == 0 || value.signum() < 0 && !note.hasSignedLines()) {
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
                throw ApiException.conflict("Przyjęcie dotyczy " + TransferLedger.named(note.getSourceNumber())
                        + ", sklepu nie można zmienić");
            }
            if (note.getReceiptNoteId() != null) {
                throw ApiException.conflict("Ta MM jest do towaru, który przyjął już " + note.getTargetName()
                        + ", więc sklepu nie można zmienić");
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
        line.article(product.getItm8(), product.getEan(), product.getName(), product.getBrand(), article.unit(),
                article.unitNet(), article.vatPercent());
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
            throw ApiException.conflict("Ta MM jest już utworzona. Zmienisz ją w Zakupach, w „MM między sklepami”");
        }
        if (note.getCancelledAt() != null) {
            throw ApiException.conflict(note.getKind() == TransferNoteKind.RECEIPT
                    ? "To przeliczenie jest odrzucone" : "Ten szkic MM jest odrzucony. Najpierw go przywróć");
        }
    }

    // --- utworzenie ---

    /**
     * „Utwórz MM” i „Przyjmij MM”: plik do folderu protokołów, realizacja zamówienia i makro w Mercalys z wydrukiem.
     * Makro, które nie ruszy, zostawia powód i „Ponów”. Wydana MM jest od razu do przeliczenia w drugim sklepie.
     */
    public TransferNoteResponse approve(UUID storeId, UUID id, TransferNoteRequests.Approve request, Actor actor) {
        return approve(storeId, id, request, actor, null);
    }

    /** {@code orderQuantities}: ilości pozycji zamówienia wpisane przez osobę (0 = nie pojechała) albo {@code null}. */
    TransferNoteResponse approve(UUID storeId, UUID id, TransferNoteRequests.Approve request, Actor actor,
            Map<UUID, BigDecimal> orderQuantities) {
        int copies = request.copies();
        Approved approved = transaction.execute(status -> {
            lock(storeId);
            TransferNote note = load(storeId, id);
            requireDraft(note);
            boolean received = note.getKind() == TransferNoteKind.RECEIPT;
            if (note.getKind() == TransferNoteKind.ISSUE) {
                if (note.getTargetStoreId() == null) {
                    throw ApiException.conflict("Najpierw wybierz sklep, dla którego jest MM");
                }
                // Drugiemu sklepowi, który MM już dostał, zmiana NIP-u nie może zablokować przyjęcia.
                sameCompany.require(storeId, note.getTargetStoreId());
                if (note.getReceiptNoteId() != null && !unpaired(storeId, note.getReceiptNoteId())) {
                    throw ApiException.conflict(note.getTargetName() + " ma już wydanie do tego przyjęcia albo je "
                            + "skorygował. Odrzuć ten szkic");
                }
            }
            if (received) {
                requireCounted(note);
            }
            List<TransferNoteLine> found = counted(id);
            long unknown = found.stream().filter(line -> line.getItm8() == null).count();
            if (unknown > 0) {
                throw ApiException.conflict("Najpierw wybierz artykuł przy nierozpoznanych pozycjach (" + unknown
                        + ") albo je usuń");
            }
            List<FileLine> content = merged(found);
            if (content.isEmpty() && received) {
                // Nic nie przyszło: w Mercalys nie ma czego wprowadzać, a sklep wydający dostaje różnicę.
                note.approve(null, copies, user(actor.userId()));
                notes.flush();
                return Approved.EMPTY;
            }
            if (content.isEmpty()) {
                throw ApiException.badRequest("MM nie ma pozycji z ilością");
            }
            if (note.getKind() == TransferNoteKind.REVERSAL) {
                requireStillThere(note, found);
                if (correctsReceipt(note)) {
                    requireWhole(note, found);
                }
                requireCorrectable(storeId, note.getSourceNoteId(), note.getSourceDocumentId(), quantities(found));
            }
            Document existing = existing(note, request);
            if (existing != null) {
                note.approve(null, copies, user(actor.userId()));
                note.choose(existing.getId(), existing.getNumber(), user(actor.userId()));
                notes.flush();
                return Approved.EXISTING;
            }
            DataEntryProtocolService.ProtocolFile file = protocolFiles.generate(storeId, ProtocolKind.TRANSFER,
                    new ProtocolRequest(content.stream()
                            .map(line -> new ProtocolRequest.Line(line.ean(), signed(note, line))).toList()),
                    actor.login());
            fileQueue.add(storeId, DefaultFolders.PROTO, "Protokół", null, null, file.fileName(), file.content(),
                    actor.userId());
            note.approve(file.fileName(), copies, user(actor.userId()));
            if (note.getKind() == TransferNoteKind.REVERSAL) {
                knowOtherArticles(note, found);
            }
            notes.flush();
            return Approved.SENT;
        });
        switch (approved) {
            case SENT -> {
                fulfillOrder(storeId, id, actor, orderQuantities);
                send(storeId, id, actor.userId());
            }
            case EXISTING -> {
                fulfillOrder(storeId, id, actor, orderQuantities);
                events.publishEvent(new DocumentChosen(storeId, id));
            }
            case EMPTY -> events.publishEvent(new Settled(id));
        }
        UUID receiptId = transaction.execute(status -> load(storeId, id).getReceiptNoteId());
        if (receiptId != null) {
            events.publishEvent(new IssuedForReceipt(storeId, id, receiptId, actor.userId()));
        } else {
            tellOther(storeId, id);
        }
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /**
     * Dokument, którym ta MM jest już w Mercalys, albo {@code null}, gdy ma ją wprowadzić makro. Bez decyzji osoby
     * podobny dokument zatrzymuje MM, bo makro wprowadziłoby towar drugi raz.
     */
    private Document existing(TransferNote note, TransferNoteRequests.Approve request) {
        if (note.hasSignedLines() && !correctsReceipt(note)) {
            return null;
        }
        boolean separate = Boolean.TRUE.equals(request.separate());
        if (separate && request.documentId() == null) {
            return null;
        }
        List<Document> same = documents.same(note);
        if (request.documentId() != null) {
            return same.stream().filter(document -> document.getId().equals(request.documentId())).findFirst()
                    .orElseThrow(() -> ApiException.conflict("Ten dokument należy już do innej MM albo ma inne ilości"));
        }
        if (same.isEmpty()) {
            return null;
        }
        List<Existing> found = same.stream().map(document -> new Existing(document.getId(), document.getNumber(),
                document.getDocumentDate().toLocalDate())).sorted(Comparator.comparing(Existing::date).reversed())
                .toList();
        throw ApiException.conflict("Ta MM wygląda na już wprowadzoną w Mercalys: " + found.stream()
                .map(one -> one.number() + " z " + one.date().format(DAY)).collect(Collectors.joining(", ")))
                .withProperty("existing", found);
    }

    /** Przyjęcie dalej nie ma ani wydania, ani korekty. */
    private boolean unpaired(UUID storeId, UUID receiptId) {
        try {
            TransferMovement summary = ledger.find(storeId, null, null, receiptId).summary();
            return summary.status() == TransferMovement.Status.UNISSUED && summary.correctionId() == null;
        } catch (ApiException e) {
            return false;
        }
    }

    /** Korekta przyjęcia bez wydania, a nie poprawa wydanej MM. */
    boolean correctsReceipt(TransferNote note) {
        return note.getKind() == TransferNoteKind.REVERSAL && note.getSourceNoteId() != null
                && notes.findById(note.getSourceNoteId())
                        .filter(source -> source.getKind() == TransferNoteKind.RECEIPT).isPresent();
    }

    /** Część przyjęcia bez wydania dalej nie miałaby właściciela. */
    private void requireWhole(TransferNote note, List<TransferNoteLine> found) {
        if (!unpaired(note.getStoreId(), note.getSourceNoteId())) {
            throw ApiException.conflict("To przyjęcie ma już wydanie albo korektę. Odrzuć ten szkic");
        }
        Map<String, BigDecimal> whole = new LinkedHashMap<>();
        ledger.find(note.getStoreId(), null, null, note.getSourceNoteId()).items()
                .forEach(item -> whole.merge(item.itm8(), item.received().stripTrailingZeros(), BigDecimal::add));
        Map<String, BigDecimal> corrected = quantities(found);
        if (!whole.keySet().equals(corrected.keySet()) || whole.entrySet().stream()
                .anyMatch(entry -> entry.getValue().compareTo(corrected.get(entry.getKey())) != 0)) {
            throw ApiException.conflict("Przyjęcie bez wydania koryguje się w całości. Odrzuć szkic i kliknij "
                    + "„Skoryguj przyjęcie” jeszcze raz");
        }
    }

    /** Do Mercalys wchodzi tylko przeliczony towar; przyjąć może też osoba, która go przeliczyła. */
    static void requireCounted(TransferNote note) {
        if (note.getCountedAt() == null) {
            throw ApiException.conflict("Tę MM trzeba najpierw przeliczyć w „Przyjęciu MM”");
        }
    }

    private static Map<String, BigDecimal> quantities(List<TransferNoteLine> found) {
        return found.stream().filter(line -> line.getItm8() != null && line.counts()).collect(Collectors.toMap(
                TransferNoteLine::getItm8, TransferNoteLine::getQuantity, BigDecimal::add));
    }

    /**
     * Kiedy sklep wydający może zmienić MM: przed przeliczeniem tylko wycofać ją w całości, a po wprowadzeniu
     * przyjęcia dowolnie. {@code changes}: zmiana ilości po ITM8. MM bez drugiego sklepu w aplikacji zmienia się bez
     * ograniczeń.
     */
    void requireCorrectable(UUID storeId, UUID noteId, UUID documentId, Map<String, BigDecimal> changes) {
        TransferLedger.Movement movement = movement(storeId, noteId, documentId);
        if (movement == null) {
            return;
        }
        TransferMovement summary = movement.summary();
        switch (summary.status()) {
            case WAITING -> {
                Map<String, BigDecimal> now = summary.lines().stream().collect(Collectors.toMap(
                        TransferMovement.Line::itm8, TransferMovement.Line::issued, BigDecimal::add));
                boolean whole = now.entrySet().stream().allMatch(entry -> entry.getValue()
                        .add(changes.getOrDefault(entry.getKey(), BigDecimal.ZERO)).signum() == 0);
                if (!whole) {
                    throw ApiException.conflict("Dopóki " + summary.toStore() + " nie przyjmie tej MM, można ją tylko "
                            + "wycofać w całości. Pojedyncze ilości poprawisz po przyjęciu");
                }
            }
            case WITHDRAWN -> throw ApiException.conflict("Ta MM jest już wycofana");
            case COUNTED, UNDERWAY -> throw ApiException.conflict(summary.toStore() + " przeliczył już tę MM. "
                    + "Poprawisz ją, gdy skończy wprowadzać przyjęcie");
            case RECOUNT -> throw ApiException.conflict(summary.toStore() + " liczy tę MM jeszcze raz. Poprawisz ją po "
                    + "przeliczeniu");
            default -> {
            }
        }
    }

    /** MM rozliczana z drugim sklepem albo {@code null}, gdy w aplikacji nie wiadomo, dla kogo była. */
    private TransferLedger.Movement movement(UUID storeId, UUID noteId, UUID documentId) {
        try {
            return ledger.find(storeId, noteId, documentId, null);
        } catch (ApiException e) {
            return null;
        }
    }

    /**
     * Poprawka z różnicy mówi, który artykuł tego sklepu to towar spoza listy z przyjęcia: od teraz to jedna pozycja,
     * bo w każdym sklepie ITM8 bywa inny.
     */
    private void knowOtherArticles(TransferNote note, List<TransferNoteLine> found) {
        Map<String, TransferNoteLine> known = found.stream().filter(line -> line.getSourceItm8() != null).collect(
                Collectors.toMap(TransferNoteLine::getSourceItm8, line -> line, (a, b) -> a));
        if (known.isEmpty()) {
            return;
        }
        List<UUID> none = List.of();
        notes.findReceipts(note.getSourceNoteId() == null ? none : List.of(note.getSourceNoteId()),
                note.getSourceDocumentId() == null ? none : List.of(note.getSourceDocumentId()))
                .forEach(receipt -> lines.findByNoteIdOrderByPosition(receipt.getId()).stream()
                        .filter(line -> line.getSourceItm8() == null && known.containsKey(line.getItm8()))
                        .forEach(line -> line.sourceArticle(known.get(line.getItm8()).getItm8(),
                                known.get(line.getItm8()).getEan())));
    }

    /** Drugi sklep od razu wie o nowej, wycofanej albo poprawionej MM. */
    private void tellOther(UUID storeId, UUID id) {
        transaction.executeWithoutResult(status -> {
            TransferNote note = load(storeId, id);
            if (note.getTargetStoreId() == null || note.getApprovedAt() == null) {
                return;
            }
            String from = stores.findById(storeId).map(TransferLedger::label).orElse("Sklep");
            switch (note.getKind()) {
                case ISSUE -> notices.send(note.getTargetStoreId(), TransferNotices.Audience.COUNTING, id,
                        "MM do przeliczenia", from + " wysłał towar: " + number(note) + ", pozycji "
                                + merged(counted(id)).size());
                case REVERSAL -> {
                    TransferLedger.Movement movement = movement(storeId, note.getSourceNoteId(),
                            note.getSourceDocumentId());
                    if (movement == null) {
                        notices.changed(note.getTargetStoreId());
                        return;
                    }
                    boolean withdrawn = movement.summary().status() == TransferMovement.Status.WITHDRAWN;
                    notices.send(note.getTargetStoreId(), withdrawn ? TransferNotices.Audience.COUNTING
                            : TransferNotices.Audience.OFFICE, id, withdrawn ? "MM wycofana" : "MM poprawiona",
                            from + (withdrawn ? " wycofał " : " wprowadza poprawki do ")
                                    + TransferLedger.named(movement.summary().number()));
                }
                case RECEIPT -> notices.changed(note.getTargetStoreId());
            }
        });
    }

    /** Dwa szkice wycofania tej samej MM nie mogą razem zdjąć więcej, niż na niej było. */
    private void requireStillThere(TransferNote note, List<TransferNoteLine> found) {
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
            result.merge(line.getItm8() != null ? line.getItm8() : "?" + line.getId(), fileLine(line),
                    (a, b) -> new FileLine(a.ean(), a.itm8(), a.name(), a.unit(), a.quantity().add(b.quantity()),
                            a.unitNet(), a.vatPercent()));
        }
        return result.values().stream().filter(line -> line.quantity().signum() != 0).toList();
    }

    /** Towar drugiego sklepu, którego ten nie ma w kartotece, jest pod nazwą z MM, bez kodów tamtego sklepu. */
    private static FileLine fileLine(TransferNoteLine line) {
        return line.getItm8() != null
                ? new FileLine(line.getEan(), line.getItm8(), line.getName(), line.getUnit(), line.getQuantity(),
                        line.getUnitNet(), line.getVatPercent())
                : new FileLine("", "", line.getReadName(), line.getUnit(), line.getQuantity(), line.getUnitNet(),
                        line.getVatPercent());
    }

    /** Ilości z MM trafiają do zamówienia; bez prawa do zamówień albo przy błędzie zostaje powód, a MM powstaje. */
    private void fulfillOrder(UUID storeId, UUID id, Actor actor, Map<UUID, BigDecimal> orderQuantities) {
        String message;
        try {
            message = transaction.execute(status -> {
                TransferNote note = load(storeId, id);
                if (note.getKind() != TransferNoteKind.ISSUE || note.getDeliOrderId() == null) {
                    return null;
                }
                if (!actor.editsOrders()) {
                    return "Zamówienie oznaczy jako zrealizowane osoba z edycją Zamówienia garmażu";
                }
                if (orderQuantities != null) {
                    return deliOrders.fulfillFromTransfer(storeId, note.getDeliOrderId(), orderQuantities, Map.of(),
                            actor.userId());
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
                        actor.userId());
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
                        : userId == null ? protocolMacros.fromCollector(storeId, note.getFileName(), note.getCopies(),
                                note.getDeviceName())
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

    /**
     * Odrzucenie szkicu albo anulowanie MM, której makro nie ruszyło lub stanęło (znacznik). Odrzucone przeliczenie
     * wraca do magazyniera.
     */
    public TransferNoteResponse cancel(UUID storeId, UUID id, UUID userId) {
        UUID other = transaction.execute(transactionStatus -> {
            lock(storeId);
            TransferNote note = load(storeId, id);
            if (note.getKind() == TransferNoteKind.ISSUE && note.getApprovedAt() != null
                    && note.getCancelledAt() == null && note.getTargetStoreId() != null) {
                lock(note.getTargetStoreId());
                TransferLedger.Movement movement = movement(storeId, id, null);
                if (movement != null && movement.summary().status() != TransferMovement.Status.WAITING
                        && movement.summary().status() != TransferMovement.Status.WITHDRAWN) {
                    if (movement.summary().receipts().stream().anyMatch(receipt -> receipt.linkedAt() != null)) {
                        throw ApiException.conflict("Najpierw cofnij połączenie tej MM z przyjęciem w "
                                + movement.summary().toStore());
                    }
                    throw ApiException.conflict(movement.summary().toStore() + " przeliczył już tę MM, więc nie można "
                            + "jej anulować");
                }
            }
            switch (status(note)) {
                case "CANCELLED" -> {
                    return null;
                }
                case "RUNNING" -> throw ApiException.conflict("Makro już działa na komputerze sklepu. Zatrzymać je "
                        + "można tylko tam (Esc).");
                case "DONE" -> throw ApiException.conflict("Ta MM jest już w Mercalys. Wycofasz ją przez „Wycofaj MM”");
                case "WAITING" -> {
                    if (note.getMacroJobId() != null) {
                        macros.cancel(storeId, note.getMacroJobId(), userId);
                    }
                }
                default -> {
                }
            }
            boolean told = note.getApprovedAt() != null || note.getKind() == TransferNoteKind.RECEIPT;
            note.cancel(users.getReferenceById(userId));
            if (note.isRecount()) {
                dispute(note, TransferDispute::reopen);
            }
            if (note.getKind() == TransferNoteKind.RECEIPT) {
                notices.send(storeId, TransferNotices.Audience.COUNTING, id, "MM do ponownego przeliczenia",
                        "Przeliczenie " + TransferLedger.named(note.getSourceNumber()) + " od " + note.getTargetName()
                                + " zostało odrzucone na komputerze");
            }
            return told ? note.getTargetStoreId() : null;
        });
        notices.changed(storeId, other);
        return get(storeId, id);
    }

    /** Ostatni spór o MM, której dotyczy to przyjęcie. */
    private void dispute(TransferNote note, java.util.function.Consumer<TransferDispute> change) {
        List<UUID> none = List.of();
        List<TransferDispute> found = disputes.findOf(note.getSourceNoteId() == null ? none
                : List.of(note.getSourceNoteId()), note.getSourceDocumentId() == null ? none
                        : List.of(note.getSourceDocumentId()));
        if (!found.isEmpty()) {
            change.accept(found.getLast());
        }
    }

    /** „Przywróć”: szkic wraca do edycji, utworzona MM czeka na „Ponów”. */
    public TransferNoteResponse restore(UUID storeId, UUID id, UUID userId) {
        UUID other = transaction.execute(status -> {
            lock(storeId);
            TransferNote note = load(storeId, id);
            if (note.getCancelledAt() == null) {
                return null;
            }
            if (note.getKind() == TransferNoteKind.RECEIPT) {
                TransferLedger.Movement movement = movement(storeId, note.getSourceNoteId(),
                        note.getSourceDocumentId());
                // Przyjęcie z Mercalys bez wydania nie ma MM, na którą by czekało; dokument sprawdza się niżej.
                if (note.isUnissued() ? !note.isConfirmation() : movement == null || movement.summary().status() != (note.isRecount()
                        ? TransferMovement.Status.RECOUNT : TransferMovement.Status.WAITING)) {
                    throw ApiException.conflict("Magazynier przeliczył już tę MM jeszcze raz");
                }
                if (note.isRecount()) {
                    dispute(note, one -> one.resolve(TransferDispute.Outcome.CORRECTED, users.getReferenceById(userId)));
                }
            }
            boolean entered = note.getEnteredAt() != null;
            if (entered && note.getDocumentId() != null && !documents.free(note.getDocumentId(), note)) {
                throw ApiException.conflict("Dokument " + note.getDocumentNumber() + " należy już do innej MM");
            }
            note.restore();
            if (note.getApprovedAt() != null && !entered) {
                note.failed("MM przywrócona: kliknij „Ponów”");
            }
            return note.getApprovedAt() != null || note.getKind() == TransferNoteKind.RECEIPT
                    ? note.getTargetStoreId() : null;
        });
        TransferNote restored = transaction.execute(status -> load(storeId, id));
        if (restored.getEnteredAt() != null && restored.getCancelledAt() == null) {
            events.publishEvent(restored.isDocumentChosen() ? new DocumentChosen(storeId, id) : new Settled(id));
        }
        notices.changed(storeId, other);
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
            if (content.isEmpty()) {
                throw ApiException.conflict("Na tej MM nic nie przyszło, więc nie ma plików");
            }
            if (note.getFileName() == null && format.equals("proto")) {
                throw ApiException.conflict("Ta MM jest już w Mercalys, więc nie ma protokołu do wczytania");
            }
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
        return mapper.toResponse(note, status, failure, status.equals("DRAFT") && withdrawal(note),
                correctsReceipt(note), note.getReceiptNoteId() != null, order == null ? null : mapper.toOrder(order),
                status.equals("DRAFT") ? warnings(note, order, found) : List.of(),
                found.stream().map(line -> mapper.toLine(line, line.getCandidates() == null ? List.of()
                        : json.readValue(line.getCandidates(), CANDIDATES))).toList(), job);
    }

    private boolean withdrawal(TransferNote note) {
        if (note.getKind() != TransferNoteKind.REVERSAL) {
            return false;
        }
        TransferLedger.Movement movement = movement(note.getStoreId(), note.getSourceNoteId(),
                note.getSourceDocumentId());
        return movement != null && movement.summary().status() == TransferMovement.Status.WAITING;
    }

    private List<String> warnings(TransferNote note, DeliOrder order, List<TransferNoteLine> found) {
        List<String> result = new ArrayList<>();
        if (note.getTargetStoreId() != null && note.getKind() == TransferNoteKind.ISSUE) {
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

    /** Oba sklepy MM zawsze w tej samej kolejności, żeby nie zablokowały się nawzajem. */
    void lockAll(UUID first, UUID second) {
        java.util.stream.Stream.of(first, second == null ? first : second).distinct().sorted().forEach(this::lock);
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
