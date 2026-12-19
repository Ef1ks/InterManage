package com.intermanage.backend.promotion.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.service.StoreRankCheck;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.Margin;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.component.LabelFile;
import com.intermanage.backend.dataentry.service.SupplierMarginService;
import com.intermanage.backend.document.repository.DocumentLineRepository;
import com.intermanage.backend.nomenclature.service.NomenclatureMarginService;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.promotion.component.PromoEntryMacro;
import com.intermanage.backend.promotion.dto.PromotionCreateRequest;
import com.intermanage.backend.promotion.dto.PromotionDraft;
import com.intermanage.backend.promotion.dto.PromotionRequestResponse;
import com.intermanage.backend.promotion.dto.PromotionSetupArticle;
import com.intermanage.backend.promotion.entity.PromotionRequest;
import com.intermanage.backend.promotion.entity.PromotionRequestLine;
import com.intermanage.backend.promotion.mapper.PromotionRequestMapper;
import com.intermanage.backend.promotion.repository.PromotionRequestLineRepository;
import com.intermanage.backend.promotion.repository.PromotionRequestRepository;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.store.service.StoreFileQueueService;

/**
 * Promocje z asystenta AI („załóż promocję na te kody, cena …, do …”), od rangi Kierownik w górę. Jedno „Tak” zakłada
 * wszystkie artykuły jedną operacją w Mercalys (osobną na każdy początek) makrem {@link PromoEntryMacro}, tym samym co
 * promocje z kolektora. Marża liczy się od ostatniego zakupu; poniżej wymaganej (jak we wprowadzaniu danych)
 * serwer wymaga potwierdzenia. Po udanym makrze cenówki promocji idą do kolejki plików sklepu, a oczekujące etykiety
 * i ceny na kasy zleca {@code PendingLabelsMacroService}.
 */
@Service
public class PromotionRequestService {

    private static final Logger log = LoggerFactory.getLogger(PromotionRequestService.class);
    static final String TOPIC = "promotion-requests";
    private static final String LABEL_FORMAT = "PRO_PRO_FOR_67";
    private static final String LABEL_LOGIN = "asystent";
    private static final int MAX_DAYS = 366;
    private static final BigDecimal MAX_PRICE = new BigDecimal("99999.99");
    private static final Set<AgentMacroStatus> QUEUED = Set.of(AgentMacroStatus.QUEUED, AgentMacroStatus.OFFERED);

    private final PromotionRequestRepository requests;
    private final PromotionRequestLineRepository lines;
    private final PromotionSetupService articles;
    private final ProductRepository products;
    private final AgentMacroService macros;
    private final AgentMacroJobRepository jobs;
    private final StoreFileQueueService fileQueue;
    private final StoreRankCheck ranks;
    private final AppUserRepository users;
    private final PromotionRequestMapper mapper;
    private final LiveEvents live;
    private final TransactionTemplate transaction;
    private final NomenclatureMarginService requiredMargins;
    private final SupplierMarginService supplierMargins;
    private final DocumentLineRepository documentLines;

    public PromotionRequestService(PromotionRequestRepository requests, PromotionRequestLineRepository lines,
            PromotionSetupService articles, ProductRepository products, AgentMacroService macros,
            AgentMacroJobRepository jobs, StoreFileQueueService fileQueue, StoreRankCheck ranks,
            AppUserRepository users, PromotionRequestMapper mapper, LiveEvents live, TransactionTemplate transaction,
            NomenclatureMarginService requiredMargins, SupplierMarginService supplierMargins,
            DocumentLineRepository documentLines) {
        this.requests = requests;
        this.lines = lines;
        this.articles = articles;
        this.products = products;
        this.macros = macros;
        this.jobs = jobs;
        this.fileQueue = fileQueue;
        this.ranks = ranks;
        this.users = users;
        this.mapper = mapper;
        this.live = live;
        this.transaction = transaction;
        this.requiredMargins = requiredMargins;
        this.supplierMargins = supplierMargins;
        this.documentLines = documentLines;
    }

    /** Promocje z asystenta zakłada Kierownik albo ranga nad nim. */
    public boolean allowed(UUID storeId, UUID userId) {
        return ranks.managerOrAbove(userId, storeId);
    }

    /** Artykuł, cena i okres sprawdzone z kartoteką, z marżą od ostatniego zakupu; nic nie zapisuje. */
    public PromotionDraft draft(UUID storeId, String code, BigDecimal price, LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        LocalDate later = from != null && from.isAfter(today) ? from : null;
        LocalDate start = later == null ? today : later;
        if (to.isBefore(start)) {
            throw ApiException.badRequest("Promocja nie może kończyć się " + to
                    + (later == null ? ": ten dzień już minął" : ", przed swoim początkiem " + start));
        }
        if (to.isAfter(start.plusDays(MAX_DAYS))) {
            throw ApiException.badRequest("Promocja może trwać najwyżej rok");
        }
        if (price.signum() <= 0 || price.compareTo(MAX_PRICE) > 0 || price.stripTrailingZeros().scale() > 2) {
            throw ApiException.badRequest("Zła cena promocji: " + price.toPlainString());
        }
        PromotionSetupArticle article = article(storeId, code);
        BigDecimal purchase = positive(article.lastPurchasePrice());
        BigDecimal margin = purchase == null || article.vatPercent() == null ? null
                : Margin.percent(price, article.vatPercent(), purchase, 2);
        BigDecimal required = requiredMargin(storeId, article);
        return new PromotionDraft(article.itm8(), article.ean(), article.name(), article.brand(), price, later, to,
                article.regularPrice(), purchase, article.lastPurchaseDate(), margin, required,
                warning(price, positive(article.regularPrice()), margin, required));
    }

    /**
     * Marża wymagana jak w tabeli wprowadzania danych: stała marża dostawcy, od którego był ostatni zakup, a bez niej
     * marża wymagana na podrodzinie, rodzinie albo rejonie; {@code null} = sklep nie ustawił progu.
     */
    private BigDecimal requiredMargin(UUID storeId, PromotionSetupArticle article) {
        Map<String, SupplierMarginService.Margins> bySupplier = supplierMargins.byCode(storeId);
        if (!bySupplier.isEmpty()) {
            String supplier = documentLines.findLastArticleSuppliers(storeId, article.itm8(), 1).stream()
                    .map(DocumentLineRepository.ArticleSupplier::getSupplierCode).filter(Objects::nonNull)
                    .findFirst().orElse(null);
            BigDecimal fixed = supplier == null ? null : bySupplier.entrySet().stream()
                    .filter(entry -> key(entry.getKey()).equals(key(supplier)))
                    .map(entry -> entry.getValue().forCode(article.subfamilyCode())).filter(Objects::nonNull)
                    .findFirst().orElse(null);
            if (fixed != null) {
                return fixed;
            }
        }
        return requiredMargins.effective(storeId, article.subfamilyCode());
    }

    private static PromotionDraft.Warning warning(BigDecimal price, BigDecimal regular, BigDecimal margin,
            BigDecimal required) {
        if (margin == null) {
            return PromotionDraft.Warning.UNKNOWN_MARGIN;
        }
        if (margin.signum() < 0 || required != null && margin.compareTo(required) < 0) {
            return PromotionDraft.Warning.LOW_MARGIN;
        }
        return regular != null && price.compareTo(regular) >= 0 ? PromotionDraft.Warning.NOT_CHEAPER : null;
    }

    /**
     * „Tak, załóż”: wszystkie artykuły albo żaden, zlecenie na każdy początek promocji i jego makro. Makro, które nie
     * ruszy (np. wyłączone makra z przeglądarki), zostawia zlecenie z powodem do „Ponów”.
     */
    public List<PromotionRequestResponse> create(UUID storeId, PromotionCreateRequest body, UUID userId) {
        checkRank(storeId, userId);
        List<UUID> ids = transaction.execute(status -> {
            lock(storeId);
            checkNotOrdered(storeId, body);
            LocalDate today = LocalDate.now(StoreTime.ZONE);
            Map<LocalDate, List<Approved>> byStart = new TreeMap<>();
            for (PromotionCreateRequest.Item item : body.items()) {
                PromotionDraft draft = draft(storeId, item.code(), item.price(), item.dateFrom(), item.dateTo());
                if (draft.warning() != null && !body.confirmed()) {
                    throw ApiException.conflict(question(draft));
                }
                List<Approved> group = byStart.computeIfAbsent(draft.dateFrom() == null ? today : draft.dateFrom(),
                        start -> new ArrayList<>());
                if (group.stream().anyMatch(other -> other.draft().itm8().equals(draft.itm8()))) {
                    throw ApiException.badRequest("Artykuł " + draft.name() + " jest na liście dwa razy");
                }
                group.add(new Approved(item.proposalId(), draft));
            }
            return byStart.entrySet().stream().map(entry -> save(storeId, userId,
                    entry.getKey().equals(today) ? null : entry.getKey(), entry.getValue())).toList();
        });
        ids.forEach(id -> send(storeId, id, userId));
        live.publish(storeId, TOPIC, Map.of());
        return ids.stream().map(id -> get(storeId, id)).toList();
    }

    private record Approved(UUID proposalId, PromotionDraft draft) {
    }

    private void checkNotOrdered(UUID storeId, PromotionCreateRequest body) {
        List<UUID> proposals = body.items().stream().map(PromotionCreateRequest.Item::proposalId)
                .filter(Objects::nonNull).toList();
        if (forProposals(storeId, proposals).values().stream()
                .anyMatch(request -> !request.status().equals("CANCELLED"))) {
            throw ApiException.conflict("Te promocje są już zlecone");
        }
    }

    private UUID save(UUID storeId, UUID userId, LocalDate start, List<Approved> items) {
        PromotionRequest request = requests.saveAndFlush(
                new PromotionRequest(storeId, start, users.getReferenceById(userId)));
        for (int i = 0; i < items.size(); i++) {
            lines.save(new PromotionRequestLine(request.getId(), i + 1, items.get(i).proposalId(),
                    items.get(i).draft()));
        }
        return request.getId();
    }

    private static String question(PromotionDraft draft) {
        return switch (draft.warning()) {
            case LOW_MARGIN -> "Marża " + draft.name() + " od ostatniego zakupu to "
                    + percent(draft.marginPercent())
                    + (draft.requiredMargin() == null ? "" : ", a wymagana " + percent(draft.requiredMargin()))
                    + ". Potwierdź, że cena jest dobra";
            case UNKNOWN_MARGIN -> "Nie znamy ceny zakupu " + draft.name()
                    + ", więc marży nie da się policzyć. Potwierdź, że cena jest dobra";
            case NOT_CHEAPER -> "Cena promocji " + draft.name()
                    + " nie jest niższa od zwykłej. Potwierdź, że cena jest dobra";
        };
    }

    private static String percent(BigDecimal value) {
        return value.toPlainString().replace('.', ',') + "%";
    }

    /** Makro, które nie ruszy, nie kasuje zlecenia: zostaje powód i „Ponów”. */
    private void send(UUID storeId, UUID id, UUID userId) {
        try {
            transaction.executeWithoutResult(status -> start(storeId, id, userId));
        } catch (ApiException e) {
            transaction.executeWithoutResult(status -> load(storeId, id).failed(e.getMessage()));
        } catch (RuntimeException e) {
            log.warn("Makro promocji z asystenta {}", id, e);
            transaction.executeWithoutResult(status -> load(storeId, id).failed("Nie udało się zlecić makra"));
        }
    }

    private void start(UUID storeId, UUID id, UUID userId) {
        lock(storeId);
        PromotionRequest request = load(storeId, id);
        AgentMacroJob previous = request.getMacroJobId() == null ? null
                : jobs.findById(request.getMacroJobId()).orElse(null);
        if (previous != null && previous.getFinishedAt() == null) {
            return;
        }
        // Ponowienie w tej samej operacji: początek makra usuwa operację z tym kodem i zakłada ją od nowa, więc w
        // Mercalys nie zostaje druga, niepełna.
        String code = previous == null ? null : PromoEntryMacro.code(previous.getMacro());
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        LocalDate later = request.getStartDate() != null && request.getStartDate().isAfter(today)
                ? request.getStartDate() : null;
        LocalDate from = later == null ? today : later;
        List<PromotionRequestLine> found = lines.findByRequestIdOrderByPosition(id);
        if (found.stream().anyMatch(line -> line.getDateTo().isBefore(from))) {
            throw ApiException.conflict("Okres tej promocji już minął. Poproś asystenta o nową");
        }
        Map<String, PromotionSetupArticle> catalog = catalog(storeId, found);
        List<PromoEntryMacro.Item> items = found.stream().map(line -> {
            PromotionSetupArticle article = catalog.get(key(line.getItm8()));
            return new PromoEntryMacro.Item(article != null && article.ean() != null ? article.ean() : line.getEan(),
                    line.getPrice(), line.getDateTo(),
                    article == null ? null : PromoEntryMacro.vatCode(article.vatPercent()));
        }).toList();
        String macro = PromoEntryMacro.build(code == null ? PromoEntryMacro.randomCode() : code,
                PromoEntryMacro.name(from, PromoEntryMacro.end(items)), later, items);
        String title = items.size() == 1 ? "Promocja z asystenta: " + found.getFirst().getName()
                : "Promocje z asystenta (" + items.size() + " art.)";
        request.sent(macros.promotions(storeId, title, macro, items.size(), null, userId).id());
        requests.flush();
    }

    /** „Ponów”: od artykułu, na którym makro stanęło, a gdy się nie da, cała operacja od nowa. */
    public PromotionRequestResponse retry(UUID storeId, UUID id, UUID userId) {
        checkRank(storeId, userId);
        PromotionRequestResponse current = get(storeId, id);
        if (!current.status().equals("FAILED")) {
            throw ApiException.conflict("To zlecenie nie czeka na ponowienie");
        }
        if (current.resumable()) {
            transaction.executeWithoutResult(status -> {
                PromotionRequest request = load(storeId, id);
                request.sent(macros.resume(storeId, request.getMacroJobId(), userId, PromoEntryMacro::resume).id());
            });
        } else {
            send(storeId, id, userId);
        }
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /** Czy makro promocji jest z asystenta (a nie z kolektora). */
    public boolean owns(UUID storeId, UUID jobId) {
        return byJob(storeId, jobId).isPresent();
    }

    /** „Spróbuj ponownie” i „Wznów” w panelu aktywności komputera: to samo co „Ponów” w asystencie. */
    public AgentMacroApi.Job retryMacro(UUID storeId, UUID jobId, UUID userId) {
        UUID id = byJob(storeId, jobId).map(PromotionRequest::getId)
                .orElseThrow(() -> ApiException.notFound("To makro nie zakładało promocji z asystenta"));
        PromotionRequestResponse retried = retry(storeId, id, userId);
        if (retried.status().equals("FAILED")) {
            throw ApiException.conflict(retried.failure());
        }
        return macros.get(storeId, transaction.execute(status -> load(storeId, id).getMacroJobId()));
    }

    private java.util.Optional<PromotionRequest> byJob(UUID storeId, UUID jobId) {
        return requests.findByMacroJobId(jobId).filter(request -> request.getStoreId().equals(storeId));
    }

    /** Anulowanie (znacznik) zlecenia, którego makro jeszcze nie ruszyło albo się nie udało. */
    public PromotionRequestResponse cancel(UUID storeId, UUID id, UUID userId) {
        checkRank(storeId, userId);
        transaction.executeWithoutResult(status -> {
            PromotionRequest request = load(storeId, id);
            switch (status(request, job(request))) {
                case "CANCELLED" -> {
                    return;
                }
                case "RUNNING" -> throw ApiException.conflict("Makro już działa na komputerze sklepu. Zatrzymać je "
                        + "można tylko tam (Esc).");
                case "DONE" -> throw ApiException.conflict("Ta promocja jest już w Mercalys");
                case "WAITING" -> macros.cancel(storeId, request.getMacroJobId(), userId);
                default -> {
                }
            }
            request.cancel(users.getReferenceById(userId));
        });
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    /** „Przywróć”: zlecenie wraca jako nieudane i czeka na „Ponów”. */
    public PromotionRequestResponse restore(UUID storeId, UUID id, UUID userId) {
        checkRank(storeId, userId);
        transaction.executeWithoutResult(status -> {
            PromotionRequest request = load(storeId, id);
            if (request.getCancelledAt() != null) {
                request.restore();
                request.failed("Zlecenie przywrócone: kliknij „Ponów”");
            }
        });
        live.publish(storeId, TOPIC, Map.of());
        return get(storeId, id);
    }

    private PromotionRequestResponse get(UUID storeId, UUID id) {
        return transaction.execute(status -> response(load(storeId, id)));
    }

    /** Najnowsze zlecenie każdej z propozycji asystenta. */
    public Map<UUID, PromotionRequestResponse> forProposals(UUID storeId, Collection<UUID> proposalIds) {
        if (proposalIds.isEmpty()) {
            return Map.of();
        }
        return transaction.execute(status -> {
            Map<UUID, UUID> byProposal = new LinkedHashMap<>();
            for (PromotionRequestLine line : lines.findByProposals(storeId, proposalIds)) {
                byProposal.putIfAbsent(line.getProposalId(), line.getRequestId());
            }
            Map<UUID, PromotionRequestResponse> responses = requests.findAllById(Set.copyOf(byProposal.values()))
                    .stream().collect(Collectors.toMap(PromotionRequest::getId, this::response));
            Map<UUID, PromotionRequestResponse> result = new LinkedHashMap<>();
            byProposal.forEach((proposal, request) -> result.put(proposal, responses.get(request)));
            return result;
        });
    }

    private PromotionRequestResponse response(PromotionRequest request) {
        AgentMacroApi.Job job = job(request);
        String status = status(request, job);
        String failure = null;
        if (status.equals("FAILED")) {
            failure = request.getFailure() != null ? request.getFailure()
                    : job != null && job.message() != null && !job.message().isBlank() ? job.message()
                            : "Makro nie skończyło (protokół w Agencie sklepu)";
        }
        return mapper.toResponse(request, status, failure, lines.countByRequestId(request.getId()), job);
    }

    private static String status(PromotionRequest request, AgentMacroApi.Job job) {
        if (request.getCancelledAt() != null) {
            return "CANCELLED";
        }
        if (request.getFailure() != null) {
            return "FAILED";
        }
        if (job == null) {
            return "WAITING";
        }
        AgentMacroStatus status = AgentMacroStatus.valueOf(job.status());
        if (QUEUED.contains(status)) {
            return "WAITING";
        }
        if (status == AgentMacroStatus.RUNNING) {
            return "RUNNING";
        }
        return status == AgentMacroStatus.DONE ? "DONE" : "FAILED";
    }

    private AgentMacroApi.Job job(PromotionRequest request) {
        return request.getMacroJobId() == null ? null : macros.peek(request.getStoreId(), request.getMacroJobId());
    }

    /** Koniec makra: kafelek odświeża stan, a po udanym cenówki promocji idą do kolejki plików sklepu. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.PROMO_ENTRY) {
            return;
        }
        Thread.ofVirtual().name("assistant-promo-" + event.jobId()).start(() -> {
            if (event.status() == AgentMacroStatus.DONE) {
                try {
                    transaction.executeWithoutResult(status -> queueLabels(event.jobId()));
                } catch (RuntimeException e) {
                    log.warn("Cenówki promocji z asystenta po makrze {}", event.jobId(), e);
                }
            }
            live.publish(event.storeId(), TOPIC, Map.of());
        });
    }

    private void queueLabels(UUID jobId) {
        PromotionRequest request = requests.findByMacroJobId(jobId).orElse(null);
        if (request == null || request.getLabelsFileId() != null) {
            return;
        }
        byte[] content = LabelFile.content(lines.findByRequestIdOrderByPosition(request.getId()).stream()
                .map(line -> new LabelFile.Line(line.getEan(), 1)).toList());
        if (content.length > 0) {
            request.labelsQueued(fileQueue.add(request.getStoreId(), DefaultFolders.PROTO, "Protokół", null, null,
                    LabelFile.fileName(LABEL_LOGIN, LABEL_FORMAT), content, null).id());
        }
    }

    private void checkRank(UUID storeId, UUID userId) {
        if (!allowed(storeId, userId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Promocje zakłada Kierownik albo wyższa ranga");
        }
    }

    /** Zlecenia promocji sklepu po kolei: ta sama propozycja nie pójdzie do dwóch makr. */
    private void lock(UUID storeId) {
        products.lockForImport("promotion-request:" + storeId);
    }

    private PromotionRequest load(UUID storeId, UUID id) {
        return requests.findByIdAndStoreId(id, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego zlecenia promocji"));
    }

    private PromotionSetupArticle article(UUID storeId, String code) {
        String digits = key(code.strip());
        List<PromotionSetupArticle> found = digits.isEmpty() ? List.of()
                : articles.articles(storeId, List.of(digits)).stream()
                        .filter(article -> article.itm8() != null && !article.draft()).toList();
        if (found.isEmpty()) {
            throw ApiException.notFound("W kartotece nie ma artykułu z kodem " + code);
        }
        // Krótki ITM8 bywa też czyimś EAN-em: wygrywa artykuł z tym ITM8.
        PromotionSetupArticle article = found.stream().filter(one -> key(one.itm8()).equals(digits)).findFirst()
                .orElse(found.getFirst());
        if (article.ean() == null || article.ean().isBlank()) {
            throw ApiException.conflict("Artykuł " + article.name() + " nie ma w kartotece EAN-u");
        }
        return article;
    }

    private Map<String, PromotionSetupArticle> catalog(UUID storeId, List<PromotionRequestLine> found) {
        List<String> codes = found.stream().flatMap(line -> Stream.of(key(line.getItm8()), key(line.getEan())))
                .distinct().toList();
        return articles.articles(storeId, codes).stream().filter(article -> article.itm8() != null)
                .collect(Collectors.toMap(article -> key(article.itm8()), Function.identity(), (a, b) -> a));
    }

    private static BigDecimal positive(BigDecimal value) {
        return value == null || value.signum() <= 0 ? null : value;
    }

    private static String key(String code) {
        return code.replaceFirst("^0+", "");
    }
}
