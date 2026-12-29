package com.intermanage.backend.storeprotocol.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.dto.ProtocolRequest;
import com.intermanage.backend.dataentry.service.DataEntryProtocolService;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.entity.ProductDraft;
import com.intermanage.backend.product.repository.ProductDraftRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.store.entity.ProtocolKind;
import com.intermanage.backend.store.service.StoreFileQueueService;
import com.intermanage.backend.store.service.StoreProtoSettingsService;
import com.intermanage.backend.storeprotocol.dto.ProtocolDraft;
import com.intermanage.backend.storeprotocol.dto.StoreProtocolCreateRequest;
import com.intermanage.backend.storeprotocol.dto.StoreProtocolResponse;
import com.intermanage.backend.storeprotocol.entity.StoreProtocol;
import com.intermanage.backend.storeprotocol.entity.StoreProtocolLine;
import com.intermanage.backend.storeprotocol.mapper.StoreProtocolMapper;
import com.intermanage.backend.storeprotocol.repository.StoreProtocolLineRepository;
import com.intermanage.backend.storeprotocol.repository.StoreProtocolRepository;
import com.intermanage.backend.transfernote.component.TransferArticles;

/**
 * Protokół (każdy rodzaj z {@link ProtocolKind}) zlecony asystentowi AI. Plik ma to samo w środku co z Wprowadzania
 * danych i strony Protokoły ({@link DataEntryProtocolService}): EAN dokładnie jak w kartotece i ilość ze znakiem. Do
 * Mercalys wprowadza go to samo makro ({@link ProtocolMacroService}). MM dla wskazanego sklepu ma własny moduł.
 */
@Service
public class StoreProtocolService {

    private static final Logger log = LoggerFactory.getLogger(StoreProtocolService.class);
    static final String TOPIC = "store-protocols";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d.MM 'o' HH:mm");
    /** Z tylu ostatnich dni szukamy takiego samego protokołu. */
    private static final int REPEAT_DAYS = 3;
    /** Pole ilości w pliku: 6 cyfr całości, a na minusie 5, bo znak zajmuje miejsce cyfry. */
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("999999.999");
    private static final BigDecimal MAX_NEGATIVE = new BigDecimal("99999.999");
    public static final int MAX_LINES = 200;

    private final StoreProtocolRepository protocols;
    private final StoreProtocolLineRepository lines;
    private final TransferArticles articles;
    private final StoreProtoSettingsService settings;
    private final DataEntryProtocolService protocolFiles;
    private final StoreFileQueueService fileQueue;
    private final ProtocolMacroService protocolMacros;
    private final AgentMacroService macros;
    private final AppUserRepository users;
    private final ProductRepository products;
    private final ProductDraftRepository drafts;
    private final StoreProtocolMapper mapper;
    private final LiveEvents live;
    private final TransactionTemplate transaction;

    public StoreProtocolService(StoreProtocolRepository protocols, StoreProtocolLineRepository lines,
            TransferArticles articles, StoreProtoSettingsService settings, DataEntryProtocolService protocolFiles,
            StoreFileQueueService fileQueue, ProtocolMacroService protocolMacros, AgentMacroService macros,
            AppUserRepository users, ProductRepository products, ProductDraftRepository drafts,
            StoreProtocolMapper mapper, LiveEvents live, TransactionTemplate transaction) {
        this.protocols = protocols;
        this.lines = lines;
        this.articles = articles;
        this.settings = settings;
        this.protocolFiles = protocolFiles;
        this.fileQueue = fileQueue;
        this.protocolMacros = protocolMacros;
        this.macros = macros;
        this.users = users;
        this.products = products;
        this.drafts = drafts;
        this.mapper = mapper;
        this.live = live;
        this.transaction = transaction;
    }

    /** Pozycja od asystenta: {@code code} albo {@code name} (niepewny artykuł wskaże osoba). */
    public record Wanted(String code, String name, BigDecimal quantity, String note) {
    }

    /** Protokół do zatwierdzenia; nic nie zapisuje. Ten sam artykuł podany dwa razy sumuje się w jednej pozycji. */
    public ProtocolDraft draft(UUID storeId, ProtocolKind kind, List<Wanted> wanted) {
        requireAllowed(storeId, kind);
        if (wanted.isEmpty()) {
            throw ApiException.badRequest("Protokół nie ma pozycji");
        }
        if (wanted.size() > MAX_LINES) {
            throw ApiException.badRequest("Protokół może mieć najwyżej " + MAX_LINES + " pozycji");
        }
        return transaction.execute(status -> {
            Map<String, ProtocolDraft.Item> items = new LinkedHashMap<>();
            for (Wanted one : wanted) {
                ProtocolDraft.Item item = item(storeId, one);
                // Nierozpoznane pozycje o tej samej nazwie mogą być różnymi towarami: każda zostaje osobno.
                items.merge(item.itm8() != null ? item.itm8() : "?" + items.size(), item,
                        StoreProtocolService::sum);
            }
            List<ProtocolDraft.Item> found = List.copyOf(items.values());
            return new ProtocolDraft(kind, kind.label(), found, value(found), warnings(storeId, kind, found));
        });
    }

    private ProtocolDraft.Item item(UUID storeId, Wanted one) {
        check(one.quantity());
        String code = one.code();
        if (code == null || code.isBlank()) {
            TransferArticles.Match match = articles.match(storeId, null, List.of(one.name()));
            if (match.product() == null) {
                return new ProtocolDraft.Item(null, null, null, null, null, null, null, one.quantity(), one.name(),
                        one.note(), match.candidates().stream().map(mapper::toCandidate).toList());
            }
            code = match.product().getItm8();
        }
        TransferArticles.Article article = articles.byCode(storeId, code);
        return mapper.toItem(article.product(), article.unit(), article.unitNet(), one.quantity(), one.name(),
                one.note());
    }

    private static ProtocolDraft.Item sum(ProtocolDraft.Item a, ProtocolDraft.Item b) {
        BigDecimal quantity = a.quantity() == null || b.quantity() == null ? null : a.quantity().add(b.quantity());
        if (quantity != null && quantity.signum() == 0) {
            // Plus i minus się zniosły: ilość wpisuje osoba albo usuwa pozycję.
            quantity = null;
        }
        return new ProtocolDraft.Item(a.itm8(), a.ean(), a.name(), a.brand(), a.unit(), a.stock(), a.unitNet(),
                quantity, a.readName(), a.note() == null ? b.note() : a.note(), a.candidates());
    }

    private static void check(BigDecimal quantity) {
        if (quantity == null) {
            return;
        }
        if (quantity.signum() == 0) {
            throw ApiException.badRequest("Ilość musi być różna od zera");
        }
        if (quantity.stripTrailingZeros().scale() > 3
                || quantity.abs().compareTo(quantity.signum() < 0 ? MAX_NEGATIVE : MAX_QUANTITY) > 0) {
            throw ApiException.badRequest("Ilość: najwyżej 6 cyfr (na minusie 5) i 3 miejsca po przecinku");
        }
    }

    private static BigDecimal value(List<ProtocolDraft.Item> items) {
        if (items.stream().anyMatch(item -> item.unitNet() == null || item.quantity() == null)) {
            return null;
        }
        return items.stream().map(item -> item.unitNet().multiply(item.quantity()))
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
    }

    private List<String> warnings(UUID storeId, ProtocolKind kind, List<ProtocolDraft.Item> items) {
        List<String> result = new ArrayList<>();
        for (ProtocolDraft.Item item : items) {
            if (item.itm8() == null || item.quantity() == null) {
                continue;
            }
            if (item.quantity().signum() > 0 && item.stock() != null && item.stock().compareTo(item.quantity()) < 0) {
                result.add(item.name() + ": w kartotece stan " + plain(item.stock()) + ", na protokole "
                        + plain(item.quantity()));
            }
            if (byPiece(item.unit()) && item.quantity().stripTrailingZeros().scale() > 0) {
                result.add(item.name() + ": towar na sztuki, a ilość to " + plain(item.quantity()));
            }
        }
        StoreProtocol same = repeated(storeId, kind, items);
        if (same != null) {
            result.add("Taki sam protokół (te same artykuły i ilości) zlecono już "
                    + DAY.format(same.getCreatedAt().atZone(StoreTime.ZONE)) + ". Sprawdź, czy nie robisz go drugi raz");
        }
        return result;
    }

    private static boolean byPiece(String unit) {
        return unit != null && unit.toLowerCase(Locale.ROOT).startsWith("szt");
    }

    /** Nieanulowany protokół z ostatnich dni z tymi samymi artykułami i ilościami albo {@code null}. */
    private StoreProtocol repeated(UUID storeId, ProtocolKind kind, List<ProtocolDraft.Item> items) {
        if (items.stream().anyMatch(item -> item.itm8() == null || item.quantity() == null)) {
            return null;
        }
        List<StoreProtocol> recent = protocols
                .findByStoreIdAndKindAndCancelledAtIsNullAndCreatedAtAfterOrderByCreatedAtDesc(storeId, kind,
                        Instant.now().minus(Duration.ofDays(REPEAT_DAYS)));
        if (recent.isEmpty()) {
            return null;
        }
        Map<String, BigDecimal> wanted = new HashMap<>();
        items.forEach(item -> wanted.put(item.itm8(), item.quantity().stripTrailingZeros()));
        Map<UUID, Map<String, BigDecimal>> earlier = new HashMap<>();
        lines.findByProtocolIdIn(recent.stream().map(StoreProtocol::getId).toList()).forEach(line -> earlier
                .computeIfAbsent(line.getProtocolId(), id -> new HashMap<>())
                .put(line.getItm8(), line.getQuantity().stripTrailingZeros()));
        return recent.stream().filter(one -> wanted.equals(earlier.get(one.getId()))).findFirst().orElse(null);
    }

    private void requireAllowed(UUID storeId, ProtocolKind kind) {
        ProtocolKind.requireNotTransfer(kind);
        if (settings.find(storeId).isHidden(kind)) {
            throw ApiException.badRequest("Protokół „" + kind.label() + "” jest wyłączony w ustawieniach sklepu");
        }
    }

    /** „Tak, wprowadź”: plik do folderu protokołów i makro. Makro, które nie ruszy, zostawia powód i „Ponów”. */
    public StoreProtocolResponse create(UUID storeId, StoreProtocolCreateRequest body, AppUserPrincipal principal) {
        requireAllowed(storeId, body.kind());
        UUID id = transaction.execute(status -> {
            lock(storeId);
            if (body.proposalId() != null) {
                StoreProtocolResponse earlier = forProposals(storeId, List.of(body.proposalId()))
                        .get(body.proposalId());
                if (earlier != null && !earlier.status().equals("CANCELLED")) {
                    throw ApiException.conflict("Ten protokół jest już zlecony");
                }
            }
            List<Product> found = new ArrayList<>();
            Set<String> used = new HashSet<>();
            for (StoreProtocolCreateRequest.Item item : body.items()) {
                check(item.quantity());
                Product product = articles.byCode(storeId, item.code()).product();
                if (!used.add(product.getItm8())) {
                    throw ApiException.badRequest("Artykuł " + product.getName()
                            + " jest na protokole dwa razy: wpisz sumę przy jednym");
                }
                found.add(product);
            }
            List<ProtocolRequest.Line> content = new ArrayList<>();
            for (int index = 0; index < found.size(); index++) {
                content.add(new ProtocolRequest.Line(fileEan(storeId, found.get(index)),
                        body.items().get(index).quantity()));
            }
            DataEntryProtocolService.ProtocolFile file = protocolFiles.generate(storeId, body.kind(),
                    new ProtocolRequest(content), principal.getUsername());
            fileQueue.add(storeId, DefaultFolders.PROTO, "Protokół", null, null, file.fileName(), file.content(),
                    principal.getId());
            StoreProtocol protocol = protocols.saveAndFlush(new StoreProtocol(storeId, body.proposalId(), body.kind(),
                    body.copies(), file.fileName(), users.getReferenceById(principal.getId())));
            for (int index = 0; index < found.size(); index++) {
                Product product = found.get(index);
                lines.save(new StoreProtocolLine(protocol.getId(), index + 1, product.getItm8(), product.getEan(),
                        product.getName(), body.items().get(index).quantity()));
            }
            return protocol.getId();
        });
        send(storeId, id, principal.getId());
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /**
     * EAN taki, jaki Wprowadzanie danych wpisuje do tabeli: z kartoteki razem z zerami na początku, a przy artykule
     * czekającym na raport ze szkicu, bez dopełniania do 13 cyfr.
     */
    private String fileEan(UUID storeId, Product product) {
        if (!product.isPending()) {
            return product.getEan();
        }
        return drafts.findPendingByEans(storeId, List.of(TransferArticles.key(product.getEan()))).stream().findFirst()
                .map(ProductDraft::getEan).orElse(product.getEan());
    }

    private void send(UUID storeId, UUID id, UUID userId) {
        try {
            transaction.executeWithoutResult(status -> start(storeId, id, userId));
        } catch (ApiException e) {
            transaction.executeWithoutResult(status -> load(storeId, id).failed(e.getMessage()));
        } catch (RuntimeException e) {
            log.warn("Makro protokołu {}", id, e);
            transaction.executeWithoutResult(status -> load(storeId, id).failed("Nie udało się zlecić makra"));
        }
    }

    private void start(UUID storeId, UUID id, UUID userId) {
        lock(storeId);
        StoreProtocol protocol = load(storeId, id);
        AgentMacroApi.Job previous = job(protocol);
        if (previous != null && previous.finishedAt() == null) {
            return;
        }
        // Zlecenie anulowane przed startem wraca do kolejki; drugie obok niego mogłoby wprowadzić protokół dwa razy.
        AgentMacroApi.Job job = previous != null && previous.status().equals(AgentMacroStatus.CANCELLED.name())
                && previous.startedAt() == null ? macros.restore(storeId, previous.id())
                        : protocolMacros.run(storeId, new AgentMacroApi.ProtocolRequest(protocol.getFileName(),
                                protocol.getCopies(), null), userId);
        protocol.sent(job.id());
        protocols.flush();
    }

    /** „Ponów”: ten sam plik i liczba kopii. */
    public StoreProtocolResponse retry(UUID storeId, UUID id, UUID userId) {
        if (!get(storeId, id).status().equals("FAILED")) {
            throw ApiException.conflict("Ten protokół nie czeka na ponowienie");
        }
        send(storeId, id, userId);
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /** Anulowanie (znacznik) protokołu, którego makro jeszcze nie ruszyło albo się nie udało. */
    public StoreProtocolResponse cancel(UUID storeId, UUID id, UUID userId) {
        transaction.executeWithoutResult(transactionStatus -> {
            lock(storeId);
            StoreProtocol protocol = load(storeId, id);
            switch (status(protocol, job(protocol))) {
                case "CANCELLED" -> {
                    return;
                }
                case "RUNNING" -> throw ApiException.conflict("Makro już działa na komputerze sklepu. Zatrzymać je "
                        + "można tylko tam (Esc).");
                case "DONE" -> throw ApiException.conflict("Protokół jest już wprowadzony w Mercalys");
                case "WAITING" -> {
                    if (protocol.getMacroJobId() != null) {
                        macros.cancel(storeId, protocol.getMacroJobId(), userId);
                    }
                }
                default -> {
                }
            }
            protocol.cancel(users.getReferenceById(userId));
        });
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /** „Przywróć”: protokół wraca jako niewprowadzony i czeka na „Ponów”. */
    public StoreProtocolResponse restore(UUID storeId, UUID id) {
        transaction.executeWithoutResult(status -> {
            lock(storeId);
            StoreProtocol protocol = load(storeId, id);
            if (protocol.getCancelledAt() != null) {
                protocol.restore();
                protocol.failed("Protokół przywrócony: kliknij „Ponów”");
            }
        });
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    private StoreProtocolResponse get(UUID storeId, UUID id) {
        return transaction.execute(status -> response(load(storeId, id)));
    }

    /** Najnowsze zlecenie każdej z propozycji asystenta. */
    public Map<UUID, StoreProtocolResponse> forProposals(UUID storeId, Collection<UUID> proposalIds) {
        if (proposalIds.isEmpty()) {
            return Map.of();
        }
        return transaction.execute(status -> protocols
                .findByStoreIdAndProposalIdInOrderByCreatedAtDescIdDesc(storeId, proposalIds).stream()
                .collect(Collectors.toMap(StoreProtocol::getProposalId, this::response, (newest, older) -> newest,
                        LinkedHashMap::new)));
    }

    private StoreProtocolResponse response(StoreProtocol protocol) {
        AgentMacroApi.Job job = job(protocol);
        String status = status(protocol, job);
        String failure = !status.equals("FAILED") ? null
                : protocol.getFailure() != null ? protocol.getFailure()
                        : job != null && job.message() != null && !job.message().isBlank() ? job.message()
                                : "Makro nie skończyło (protokół w Agencie sklepu)";
        return mapper.toResponse(protocol, status, failure, lines.findByProtocolIdOrderByPosition(protocol.getId()),
                job);
    }

    /** Trwające i udane makro ma pierwszeństwo przed anulowaniem: ktoś mógł je przywrócić w panelu aktywności. */
    private static String status(StoreProtocol protocol, AgentMacroApi.Job job) {
        if (job != null && job.finishedAt() == null) {
            return job.status().equals(AgentMacroStatus.RUNNING.name()) ? "RUNNING" : "WAITING";
        }
        if (job != null && job.status().equals(AgentMacroStatus.DONE.name())) {
            return "DONE";
        }
        if (protocol.getCancelledAt() != null) {
            return "CANCELLED";
        }
        return job == null && protocol.getFailure() == null ? "WAITING" : "FAILED";
    }

    private AgentMacroApi.Job job(StoreProtocol protocol) {
        return protocol.getMacroJobId() == null ? null
                : macros.peek(protocol.getStoreId(), protocol.getMacroJobId());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() == AgentMacroKind.PROTOCOL) {
            live.publish(event.storeId(), TOPIC, Map.of());
        }
    }

    /** Protokoły sklepu po kolei: podwójne kliknięcie nie zrobi dwóch plików. */
    private void lock(UUID storeId) {
        products.lockForImport("store-protocol:" + storeId);
    }

    private StoreProtocol load(UUID storeId, UUID id) {
        return protocols.findByIdAndStoreId(id, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego protokołu"));
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString().replace('.', ',');
    }
}
