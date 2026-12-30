package com.intermanage.backend.promotion.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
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
import org.springframework.data.domain.Limit;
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
import com.intermanage.backend.produce.component.RegularPriceMacro;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.promotion.component.ArticleLookup;
import com.intermanage.backend.promotion.component.PriceChangeMacro;
import com.intermanage.backend.promotion.component.PromoEntryMacro;
import com.intermanage.backend.promotion.dto.PriceChangeArticle;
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
 * promocje z kolektora. Zmiana ceny („zmień cenę na …”, „zmień cenę zakupu na …”) to takie samo zlecenie bez daty
 * końca, makrem {@link PriceChangeMacro} (cena zakupu na karcie, taryfa sprzedaży od dziś bez Promo), z oczekującymi
 * etykietami i cenami na kasy na końcu. Marża liczy się od ostatniego zakupu; poniżej wymaganej (jak we wprowadzaniu danych) serwer wymaga
 * potwierdzenia. Po udanym makrze promocji jej cenówki idą do kolejki plików sklepu, a oczekujące etykiety (i ceny na
 * kasy po promocji) zleca {@code PendingLabelsMacroService}.
 */
@Service
public class PromotionRequestService {

    private static final Logger log = LoggerFactory.getLogger(PromotionRequestService.class);
    static final String TOPIC = "promotion-requests";
    private static final String LABEL_FORMAT = "PRO_PRO_FOR_67";
    private static final String LABEL_LOGIN = "asystent";
    /** Ile ostatnich zmian ceny artykułu sprawdzamy, żeby znaleźć tę, która już weszła. */
    private static final int RECENT_CHANGES = 10;
    private static final int MAX_DAYS = 366;
    private static final BigDecimal MAX_PRICE = new BigDecimal("99999.99");
    private static final Set<AgentMacroStatus> QUEUED = Set.of(AgentMacroStatus.QUEUED, AgentMacroStatus.OFFERED);

    private final PromotionRequestRepository requests;
    private final PromotionRequestLineRepository lines;
    private final ArticleLookup articles;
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
            ArticleLookup articles, ProductRepository products, AgentMacroService macros,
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
        if (to == null) {
            return priceDraft(storeId, code, price, null);
        }
        if (price == null) {
            throw ApiException.badRequest("Podaj cenę promocji");
        }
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
        checkPrice(price, "promocji");
        PromotionSetupArticle article = article(storeId, code);
        BigDecimal purchase = positive(article.lastPurchasePrice());
        BigDecimal margin = margin(article, price, purchase);
        BigDecimal required = requiredMargin(storeId, article);
        return new PromotionDraft(article.itm8(), article.ean(), article.name(), article.brand(), price, later, to,
                article.regularPrice(), purchase, article.lastPurchaseDate(), margin, required,
                warning(price, positive(article.regularPrice()), margin, required), null);
    }

    /**
     * Zmiana ceny zwykłej od dziś (bez końca), ceny zakupu netto na karcie albo obu ({@code null} = bez zmiany): ta sama
     * kartoteka i marża co w promocji, bez ostrzeżenia o cenie wyższej od obecnej. Marża liczy się od nowej ceny zakupu,
     * a przy samej cenie zakupu od obecnej ceny sprzedaży. Ta sama cena sprzedaży co obecna bez ceny zakupu to błąd.
     */
    public PromotionDraft priceDraft(UUID storeId, String code, BigDecimal price, BigDecimal newPurchasePrice) {
        if (price == null && newPurchasePrice == null) {
            throw ApiException.badRequest("Podaj nową cenę sprzedaży albo zakupu");
        }
        if (price != null) {
            checkPrice(price, "sprzedaży");
        }
        if (newPurchasePrice != null) {
            checkPrice(newPurchasePrice, "zakupu");
        }
        PromotionSetupArticle article = article(storeId, code);
        BigDecimal current = transaction.execute(status -> currentPrice(storeId, article));
        BigDecimal changed = price;
        if (price != null && current != null && current.compareTo(price) == 0) {
            if (newPurchasePrice == null) {
                throw ApiException.conflict("Artykuł " + article.name() + " już kosztuje " + money(price) + " zł");
            }
            changed = null;
        }
        BigDecimal lastPurchase = positive(article.lastPurchasePrice());
        BigDecimal sale = changed == null ? current : changed;
        BigDecimal margin = sale == null ? null
                : margin(article, sale, newPurchasePrice == null ? lastPurchase : newPurchasePrice);
        BigDecimal required = requiredMargin(storeId, article);
        return new PromotionDraft(article.itm8(), article.ean(), article.name(), article.brand(), changed, null, null,
                current, lastPurchase, article.lastPurchaseDate(), margin, required,
                warning(sale, null, margin, required), newPurchasePrice);
    }

    /** Okno „Zmień cenę” na karcie artykułu; nic nie zapisuje. */
    public PriceChangeArticle priceArticle(UUID storeId, String code, UUID userId) {
        boolean allowed = allowed(storeId, userId);
        return transaction.execute(status -> {
            PromotionSetupArticle article = article(storeId, code);
            PriceChangeArticle.Order order = lines.findPriceChanges(storeId, article.itm8(), Limit.of(1)).stream()
                    .findFirst().map(line -> {
                        PromotionRequest request = load(storeId, line.getRequestId());
                        return new PriceChangeArticle.Order(response(request), line.getPrice(),
                                line.getNewPurchasePrice(), request.getCreatedAt());
                    }).orElse(null);
            return new PriceChangeArticle(article.itm8(), article.ean(), article.name(), article.vatPercent(),
                    currentPrice(storeId, article), positive(article.lastPurchasePrice()), article.lastPurchaseDate(),
                    requiredMargin(storeId, article), allowed, order);
        });
    }

    /**
     * Cena zwykła na teraz: z ostatniej udanej zmiany, dopóki nie ma nowszego raportu kartoteki albo cen z kas
     * (pomyłkę da się wtedy od razu cofnąć na dawną cenę), a bez niej z kartoteki. Wymaga transakcji.
     */
    private BigDecimal currentPrice(UUID storeId, PromotionSetupArticle article) {
        BigDecimal reported = positive(article.regularPrice());
        Product product = products.findByStoreIdAndItm8(storeId, article.itm8()).orElse(null);
        if (product == null || product.getLastSeenImport() == null
                || product.getLastSeenImport().getReportGeneratedAt() == null) {
            return reported;
        }
        Instant reportedAt = Stream.of(product.getLastSeenImport().getReportGeneratedAt(), product.getSalePriceAt())
                .filter(Objects::nonNull).max(Comparator.naturalOrder()).orElseThrow()
                .atZone(StoreTime.ZONE).toInstant();
        for (PromotionRequestLine line : lines.findPriceChanges(storeId, article.itm8(), Limit.of(RECENT_CHANGES))) {
            PromotionRequest request = load(storeId, line.getRequestId());
            if (!request.getCreatedAt().isAfter(reportedAt)) {
                break;
            }
            if (line.getPrice() != null && status(request, job(request)).equals("DONE")) {
                return line.getPrice();
            }
        }
        return reported;
    }

    /** Z karty artykułu nie zlecamy drugiej zmiany, zanim skończy się pierwsza: wygrałaby ta, która wejdzie później. */
    private void checkNoChangeInProgress(UUID storeId, PromotionDraft draft) {
        lines.findPriceChanges(storeId, draft.itm8(), Limit.of(1)).stream().findFirst()
                .map(line -> load(storeId, line.getRequestId()))
                .filter(request -> Set.of("WAITING", "RUNNING").contains(status(request, job(request))))
                .ifPresent(request -> {
                    throw ApiException.conflict("Cena artykułu " + draft.name() + " jest już zmieniana");
                });
    }

    private static void checkPrice(BigDecimal price, String what) {
        if (price.signum() <= 0 || price.compareTo(MAX_PRICE) > 0 || price.stripTrailingZeros().scale() > 2) {
            throw ApiException.badRequest("Zła cena " + what + ": " + price.toPlainString());
        }
    }

    private static BigDecimal margin(PromotionSetupArticle article, BigDecimal price, BigDecimal purchase) {
        return purchase == null || article.vatPercent() == null ? null
                : Margin.percent(price, article.vatPercent(), purchase, 2);
    }

    private static String money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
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
            List<Approved> priceChanges = new ArrayList<>();
            for (PromotionCreateRequest.Item item : body.items()) {
                PromotionDraft draft = item.dateTo() == null
                        ? priceDraft(storeId, item.code(), item.price(), item.newPurchasePrice())
                        : draft(storeId, item.code(), item.price(), item.dateFrom(), item.dateTo());
                if (item.proposalId() == null && item.dateTo() == null) {
                    checkNoChangeInProgress(storeId, draft);
                }
                if (draft.warning() != null && !body.confirmed()) {
                    throw ApiException.conflict(question(draft));
                }
                List<Approved> group = draft.dateTo() == null ? priceChanges
                        : byStart.computeIfAbsent(draft.dateFrom() == null ? today : draft.dateFrom(),
                                start -> new ArrayList<>());
                if (group.stream().anyMatch(other -> other.draft().itm8().equals(draft.itm8()))) {
                    throw ApiException.badRequest("Artykuł " + draft.name() + " jest na liście dwa razy");
                }
                group.add(new Approved(item.proposalId(), draft));
            }
            List<UUID> saved = new ArrayList<>(byStart.entrySet().stream().map(entry -> save(storeId, userId,
                    entry.getKey().equals(today) ? null : entry.getKey(), false, entry.getValue())).toList());
            if (!priceChanges.isEmpty()) {
                saved.add(save(storeId, userId, null, true, priceChanges));
            }
            return saved;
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

    private UUID save(UUID storeId, UUID userId, LocalDate start, boolean priceChange, List<Approved> items) {
        PromotionRequest request = requests.saveAndFlush(
                new PromotionRequest(storeId, start, priceChange, users.getReferenceById(userId)));
        for (int i = 0; i < items.size(); i++) {
            lines.save(new PromotionRequestLine(request.getId(), i + 1, items.get(i).proposalId(),
                    items.get(i).draft()));
        }
        return request.getId();
    }

    private static String question(PromotionDraft draft) {
        return switch (draft.warning()) {
            case LOW_MARGIN -> "Marża " + draft.name()
                    + (draft.newPurchasePrice() == null ? " od ostatniego zakupu to " : " od nowej ceny zakupu to ")
                    + percent(draft.marginPercent())
                    + (draft.requiredMargin() == null ? "" : ", a wymagana " + percent(draft.requiredMargin()))
                    + ". Potwierdź, że cena jest dobra";
            case UNKNOWN_MARGIN -> "Nie znamy ceny " + (draft.newPurchasePrice() == null ? "zakupu " : "sprzedaży albo stawki VAT ")
                    + draft.name() + ", więc marży nie da się policzyć. Potwierdź, że cena jest dobra";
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
            log.warn("Makro promocji albo zmiany ceny z asystenta {}", id, e);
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
        if (request.isPriceChange()) {
            startPriceChange(storeId, request, userId);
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

    /**
     * Zmiana cen: cena zakupu na karcie, taryfa sprzedaży od dnia makra bez Promo i bez końca, na końcu oczekujące
     * etykiety i ceny na kasy. Ponowienie robi wszystko od nowa (cena zakupu już zmieniona zostaje, a taryfa z tą datą =
     * Mercalys pyta o zachowanie wpisu, makro odpowiada Tak).
     */
    private void startPriceChange(UUID storeId, PromotionRequest request, UUID userId) {
        List<PromotionRequestLine> found = lines.findByRequestIdOrderByPosition(request.getId());
        Map<String, PromotionSetupArticle> catalog = catalog(storeId, found);
        List<PriceChangeMacro.Item> items = found.stream().map(line -> {
            PromotionSetupArticle article = catalog.get(key(line.getItm8()));
            return new PriceChangeMacro.Item(article != null && article.ean() != null ? article.ean() : line.getEan(),
                    line.getItm8(), line.getName(), line.getPrice(), line.getNewPurchasePrice(),
                    article == null ? null : RegularPriceMacro.vatCode(article.vatPercent()));
        }).toList();
        String title = items.size() == 1
                ? (found.getFirst().getProposalId() == null ? "Zmiana ceny: " : "Zmiana ceny z asystenta: ")
                        + found.getFirst().getName()
                : "Zmiany cen z asystenta (" + items.size() + " art.)";
        request.sent(macros.regularPrices(storeId, title,
                PriceChangeMacro.build(items, LocalDate.now(StoreTime.ZONE)), items.size(), userId).id());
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

    /** Czy makro promocji albo ceny zwykłej jest z asystenta (a nie z kolektora, świeżych albo dostawy z bazy). */
    public boolean owns(UUID storeId, UUID jobId) {
        return byJob(storeId, jobId).isPresent();
    }

    /** „Spróbuj ponownie” i „Wznów” w panelu aktywności komputera: to samo co „Ponów” w asystencie. */
    public AgentMacroApi.Job retryMacro(UUID storeId, UUID jobId, UUID userId) {
        UUID id = byJob(storeId, jobId).map(PromotionRequest::getId)
                .orElseThrow(() -> ApiException.notFound("To makro nie było zleceniem z asystenta"));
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
                case "DONE" -> throw ApiException.conflict(request.isPriceChange() ? "Ta cena jest już w Mercalys"
                        : "Ta promocja jest już w Mercalys");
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
        return mapper.toResponse(request, status, failure, lines.countByRequestId(request.getId()), job,
                request.isPriceChange() && status.equals("DONE") ? note(request, job) : null);
    }

    /** Czego udane makro zmiany cen nie zmieniło, np. „GALART: ceny zakupu nie da się zmienić, pole … zablokowane”. */
    private String note(PromotionRequest request, AgentMacroApi.Job job) {
        Map<String, String> skipped = PriceChangeMacro.skipped(job == null ? null : job.message());
        if (skipped.isEmpty()) {
            return null;
        }
        return lines.findByRequestIdOrderByPosition(request.getId()).stream()
                .filter(line -> skipped.containsKey(key(line.getItm8())))
                .map(line -> (line.getName() == null ? line.getEan() : line.getName()) + ": "
                        + skipped.get(key(line.getItm8())) + ".")
                .collect(Collectors.joining(" "));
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
        if (event.kind() != AgentMacroKind.PROMO_ENTRY && event.kind() != AgentMacroKind.REGULAR_PRICE) {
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
        // Po zmianie ceny cenówki to oczekujące etykiety z tego samego makra, bez pliku promocji.
        if (request == null || request.isPriceChange() || request.getLabelsFileId() != null) {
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
            throw new ApiException(HttpStatus.FORBIDDEN, "Promocje i zmiany cen zleca Kierownik albo wyższa ranga");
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
        return articles.price(storeId, code.strip());
    }

    private Map<String, PromotionSetupArticle> catalog(UUID storeId, List<PromotionRequestLine> found) {
        List<String> codes = found.stream().flatMap(line -> Stream.of(key(line.getItm8()), key(line.getEan())))
                .distinct().toList();
        Map<String, PromotionSetupArticle> result = new java.util.HashMap<>();
        // Zlecenie sprzed raportu ma w ITM8 EAN artykułu: znajdzie go też, gdy ITM8 jest już znany.
        articles.prices(storeId, codes).forEach(article -> {
            result.putIfAbsent(key(article.itm8()), article);
            result.putIfAbsent(key(article.code()), article);
        });
        return result;
    }

    private static BigDecimal positive(BigDecimal value) {
        return value == null || value.signum() <= 0 ? null : value;
    }

    private static String key(String code) {
        return code.replaceFirst("^0+", "");
    }
}
