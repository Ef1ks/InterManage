package com.intermanage.backend.product.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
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
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
import com.intermanage.backend.agent.service.AgentDataUpdateService;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.agent.service.StoreAgentService;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.dto.ProductFileRequest;
import com.intermanage.backend.dataentry.service.DataEntryProductFileService;
import com.intermanage.backend.dataentry.service.DataEntryService;
import com.intermanage.backend.product.component.PendingProduct;
import com.intermanage.backend.product.component.ProductCodeLinkMacro;
import com.intermanage.backend.product.dto.CodeLinkArticleDraft;
import com.intermanage.backend.product.dto.CodeLinkArticleRequest;
import com.intermanage.backend.product.dto.ProductCodeLinkRequest;
import com.intermanage.backend.product.dto.ProductCodeLinkResponse;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.entity.ProductCodeLink;
import com.intermanage.backend.product.repository.ProductCodeLinkRepository;
import com.intermanage.backend.product.repository.ProductCodeRepository;
import com.intermanage.backend.product.repository.ProductImportRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.store.service.StoreFileQueueService;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;

/**
 * Makro dopięcia kodów ({@link ProductCodeLinkMacro}, {@code CODE_LINK}): rusza od razu po zatwierdzeniu kodu i zabiera
 * wszystkie czekające kody sklepu, po kilka kodów na artykuł. Po makrze każdy kod jest dopięty, nieudany z powodem
 * („Ponów” zleca go jeszcze raz) albo czeka na artykuł, którego karty w Mercalys nie było: ten zakłada plik CADBEZP na
 * dostawcę {@value #ARTICLE_SUPPLIER} z cenami od pracownika, a po jego wczytaniu makro dopina kod jeszcze raz.
 */
@Service
public class ProductCodeLinkMacroService {

    private static final Logger log = LoggerFactory.getLogger(ProductCodeLinkMacroService.class);
    /** Dostawca artykułów zakładanych bez faktury (jak nowe artykuły spożywcze z dostawy z bazy). */
    static final String ARTICLE_SUPPLIER = "538";
    private static final String FILE_LABEL = "Nowe i zmienione artykuły";
    private static final int SIBLING_LIMIT = 12;
    /** Ile kodów starego artykułu makro próbuje po kolei, szukając nowego kodu priorytetowego. */
    private static final int OTHER_CODES_LIMIT = 20;
    private static final int EAN_LENGTH = 13;
    private static final int SHORT_EAN_LENGTH = 8;
    private static final String TOPIC = "product-code-links";
    /** Kod stawki VAT w Mercalys ({@code products.vat_code}) i jej wysokość. */
    private static final Map<Integer, BigDecimal> VAT_BY_CODE = Map.of(1, BigDecimal.valueOf(23), 2,
            BigDecimal.valueOf(8), 6, BigDecimal.valueOf(5));

    private final ProductCodeLinkRepository links;
    private final ProductCodeLinkService codeLinks;
    private final ProductRepository products;
    private final ProductCodeRepository productCodes;
    private final ProductImportRepository imports;
    private final SupplierRepository suppliers;
    private final AgentMacroService macros;
    private final AgentMacroJobRepository jobs;
    private final StoreAgentService agents;
    private final DataEntryProductFileService productFiles;
    private final StoreFileQueueService fileQueue;
    private final AgentDataUpdateService dataUpdates;
    private final LiveEvents live;
    private final TransactionTemplate transaction;
    private final ApplicationEventPublisher events;

    public ProductCodeLinkMacroService(ProductCodeLinkRepository links, ProductCodeLinkService codeLinks,
            ProductRepository products, ProductCodeRepository productCodes, ProductImportRepository imports, SupplierRepository suppliers,
            AgentMacroService macros, AgentMacroJobRepository jobs, StoreAgentService agents,
            DataEntryProductFileService productFiles, StoreFileQueueService fileQueue,
            AgentDataUpdateService dataUpdates, LiveEvents live, TransactionTemplate transaction,
            ApplicationEventPublisher events) {
        this.events = events;
        this.dataUpdates = dataUpdates;
        this.links = links;
        this.codeLinks = codeLinks;
        this.products = products;
        this.productCodes = productCodes;
        this.imports = imports;
        this.suppliers = suppliers;
        this.macros = macros;
        this.jobs = jobs;
        this.agents = agents;
        this.productFiles = productFiles;
        this.fileQueue = fileQueue;
        this.live = live;
        this.transaction = transaction;
    }

    /** „Tak” w czacie: zlecenie i od razu makro (makro, które nie ruszy, zostawia zlecenie z powodem). */
    public ProductCodeLinkResponse create(UUID storeId, String itm8, String ean, boolean noDeposit, UUID userId) {
        UUID id = transaction.execute(status -> codeLinks.create(storeId, itm8, ean, noDeposit, userId).getId());
        start(storeId, userId);
        return codeLinks.get(storeId, id);
    }

    /**
     * Jedno „Tak” na kilka kodów z odpowiedzi asystenta: wszystkie zlecenia albo żadne i jedno makro, w którym kody
     * jednego artykułu dopinają się na jednej karcie.
     */
    public List<ProductCodeLinkResponse> createAll(UUID storeId, List<ProductCodeLinkRequest> codes, UUID userId) {
        List<UUID> ids = transaction.execute(status -> codes.stream()
                .map(code -> (Boolean.TRUE.equals(code.removal())
                        ? codeLinks.createRemoval(storeId, code.itm8(), code.ean(), userId)
                        : codeLinks.create(storeId, code.itm8(), code.ean(), Boolean.TRUE.equals(code.noDeposit()),
                                code.salePack(), code.priceFactor(), Boolean.TRUE.equals(code.moved()), userId))
                        .getId())
                .toList());
        start(storeId, userId);
        return ids.stream().map(id -> codeLinks.get(storeId, id)).toList();
    }

    /** „Ponów”: nieudany kod jeszcze raz do makra. */
    public ProductCodeLinkResponse retry(UUID storeId, UUID id, UUID userId) {
        requeue(storeId, id);
        start(storeId, userId);
        return codeLinks.get(storeId, id);
    }

    /** „Ponów wszystkie”: nieudane kody razem do jednego makra; wszystkie albo żaden. */
    public List<ProductCodeLinkResponse> retryAll(UUID storeId, List<UUID> ids, UUID userId) {
        List<UUID> distinct = ids.stream().distinct().toList();
        transaction.executeWithoutResult(status -> distinct.forEach(id -> requeue(storeId, id)));
        start(storeId, userId);
        return distinct.stream().map(id -> codeLinks.get(storeId, id)).toList();
    }

    /** Nieudany kod wraca do czekających, bez zlecania makra ({@link #start}); 409, gdy nie czeka na ponowienie. */
    public void requeue(UUID storeId, UUID id) {
        transaction.executeWithoutResult(status -> {
            ProductCodeLink link = active(storeId, id);
            if (link.getJobId() != null) {
                throw ApiException.conflict("Makro właśnie zajmuje się tym kodem");
            }
            if (link.getDoneAt() != null || link.getNoArticleAt() != null || link.getFailure() == null) {
                throw ApiException.conflict("Ten kod nie czeka na ponowienie");
            }
            link.queued(null);
        });
    }

    /**
     * Makro dla wszystkich kodów sklepu gotowych do dopięcia. Osobna transakcja: zlecenie, którego kolejka makr nie
     * przyjmie (wyłączone makra z przeglądarki, brak agenta), zostaje z powodem do „Ponów”.
     */
    public void start(UUID storeId, UUID userId) {
        start(storeId, userId, Set.of());
    }

    /**
     * {@code pricesLater}: kody, po których zaraz idzie makro PLU z etykietami i cenami na kasy. Makro samych takich
     * kodów ich nie wysyła, żeby przy kilku artykułach szły raz, na końcu.
     */
    public void start(UUID storeId, UUID userId, Set<UUID> pricesLater) {
        try {
            transaction.executeWithoutResult(status -> {
                // Dwa „Tak” naraz nie zlecą tego samego kodu dwa razy.
                products.lockForImport("code-link:" + storeId);
                List<ProductCodeLink> ready = links.findStartable(storeId);
                if (ready.isEmpty()) {
                    return;
                }
                Map<String, Product> byItm8 = products.findByStoreIdAndItm8In(storeId,
                        ready.stream().map(ProductCodeLink::getItm8).distinct().toList()).stream()
                        .collect(Collectors.toMap(Product::getItm8, Function.identity()));
                Map<String, List<ProductCodeLink>> grouped = new LinkedHashMap<>();
                List<ProductCodeLinkMacro.Item> moves = new ArrayList<>();
                List<ProductCodeLink> moved = new ArrayList<>();
                List<ProductCodeLinkMacro.Removal> removals = new ArrayList<>();
                for (ProductCodeLink link : ready) {
                    if (link.isRemoval()) {
                        removals.add(removal(storeId, link));
                        moved.add(link);
                        continue;
                    }
                    Product product = link.getArticleEan() == null ? byItm8.get(link.getItm8())
                            : reported(storeId, link.getArticleEan());
                    boolean created = link.getArticleEan() != null && product == null;
                    if (created || link.getMovedFromItm8() != null && product != null && product.getEan() != null
                            && !product.getEan().isBlank()) {
                        // Przenoszony kod ma własny krok: gdy nie da się go usunąć ze starego artykułu, odpada tylko on.
                        moves.add(new ProductCodeLinkMacro.Item(created ? link.getItm8() : product.getItm8(),
                                created ? link.getArticleEan() : product.getEan(), link.getName(),
                                List.of(code(link)), created, release(storeId, link)));
                        moved.add(link);
                    } else if (product == null || product.getEan() == null || product.getEan().isBlank()) {
                        link.failed("Artykułu " + ProductCodeLinkMacro.key(link.getItm8())
                                + " nie ma w kartotece z EAN-em, po którym makro otworzy jego kartę");
                    } else {
                        byItm8.putIfAbsent(product.getItm8(), product);
                        grouped.computeIfAbsent(product.getItm8(), key -> new ArrayList<>()).add(link);
                    }
                }
                if (grouped.isEmpty() && moves.isEmpty() && removals.isEmpty()) {
                    return;
                }
                List<ProductCodeLinkMacro.Item> items = new ArrayList<>(grouped.entrySet().stream().map(entry -> {
                    Product product = byItm8.get(entry.getKey());
                    return new ProductCodeLinkMacro.Item(product.getItm8(), product.getEan(), product.getName(),
                            entry.getValue().stream().map(ProductCodeLinkMacroService::code).toList());
                }).toList());
                items.addAll(moves);
                moved.forEach(link -> grouped.put(link.getId().toString(), List.of(link)));
                int count = grouped.values().stream().mapToInt(List::size).sum();
                boolean sendPrices = grouped.values().stream().flatMap(List::stream)
                        .anyMatch(link -> !pricesLater.contains(link.getId()));
                AgentMacroApi.Job job = macros.codeLinks(storeId, title(grouped.values()), ProductCodeLinkMacro
                        .build(items, removals, sendPrices), count, userId);
                grouped.values().forEach(group -> group.forEach(link -> link.queued(job.id())));
            });
        } catch (ApiException e) {
            transaction.executeWithoutResult(status -> links.findStartable(storeId)
                    .forEach(link -> link.failed("Makro nie ruszyło: " + e.getMessage())));
        }
        live.publish(storeId, TOPIC, Map.of());
    }

    private static ProductCodeLinkMacro.Code code(ProductCodeLink link) {
        return new ProductCodeLinkMacro.Code(link.getEan(), link.isNoDeposit(), link.getSalePack(),
                link.getPriceFactor());
    }

    /** Świeżo założony artykuł, gdy raport kartoteki już go ma; {@code null}, gdy jeszcze nie. */
    private Product reported(UUID storeId, String articleEan) {
        List<ProductCodeLinkService.CodeOwner> owners = codeLinks.owners(storeId, articleEan);
        return owners.size() != 1 ? null
                : products.findByStoreIdAndItm8(storeId, owners.getFirst().itm8()).orElse(null);
    }

    /**
     * Usunięcie kodu ze starego artykułu: jego inne zwykłe kody (priorytet, gdy przenoszony kod go ma; bez kodów
     * promocyjnych, bo mają obniżkę) i wolny losowy EAN, gdy innego kodu nie ma.
     */
    private ProductCodeLinkMacro.Release release(UUID storeId, ProductCodeLink link) {
        String from = link.getMovedFromItm8();
        if (from == null) {
            return null;
        }
        String moved = ProductCodeLinkMacro.key(link.getEan());
        List<String> others = productCodes.findCurrentByItm8s(storeId, List.of(from)).stream()
                .filter(code -> code.getPriceFactor() == null || code.getPriceFactor().compareTo(BigDecimal.ONE) >= 0)
                .map(code -> ProductCodeLinkMacro.key(code.getEan())).filter(code -> !code.equals(moved)).distinct()
                .limit(OTHER_CODES_LIMIT).toList();
        String spare;
        do {
            spare = ProductCodeLinkService.spareCode();
        } while (!codeLinks.owners(storeId, spare).isEmpty());
        String name = products.findByStoreIdAndItm8(storeId, from).map(Product::getName).orElse(from);
        return new ProductCodeLinkMacro.Release(from, name, others, spare);
    }

    /**
     * Samo usunięcie kodu, bez nowego losowego: priorytet może dostać tylko kod, który artykuł już ma. Kody artykułu
     * czytamy przy każdym makrze od nowa, bo między „Tak” a „Ponów” mogły się zmienić.
     */
    private ProductCodeLinkMacro.Removal removal(UUID storeId, ProductCodeLink link) {
        Product product = link.getArticleEan() == null ? null : reported(storeId, link.getArticleEan());
        String itm8 = product == null ? link.getItm8() : product.getItm8();
        boolean created = link.getArticleEan() != null && product == null;
        return new ProductCodeLinkMacro.Removal(link.getEan(), new ProductCodeLinkMacro.Release(itm8,
                link.getName(), codeLinks.priorityCandidates(storeId, itm8, link).stream().limit(OTHER_CODES_LIMIT)
                        .toList(), null, created));
    }

    private static String title(Collection<List<ProductCodeLink>> groups) {
        List<ProductCodeLink> all = groups.stream().flatMap(List::stream).toList();
        if (all.stream().allMatch(ProductCodeLink::isRemoval)) {
            return all.size() == 1 ? "Usunięcie kodu: " + ProductCodeLinkMacro.key(all.getFirst().getEan()) + " z "
                    + all.getFirst().getName() : "Usunięcie kodów (" + all.size() + ")";
        }
        if (all.size() == 1) {
            return ProductCodeLinkMacro.TITLE + ": " + ProductCodeLinkMacro.key(all.getFirst().getEan()) + " → "
                    + all.getFirst().getName();
        }
        return all.stream().map(ProductCodeLink::getItm8).distinct().count() == 1 ? ProductCodeLinkMacro.TITLE + " (" + all.size() + ") → " + all.getFirst().getName()
                : ProductCodeLinkMacro.TITLE + " (" + all.size() + ")";
    }

    /** Koniec makra dopięcia albo pliku z artykułem, którego w Mercalys nie było. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        if (event.kind() != AgentMacroKind.CODE_LINK && event.kind() != AgentMacroKind.PRODUCT_FILES) {
            return;
        }
        Thread.ofVirtual().name("code-link-" + event.jobId()).start(() -> {
            try {
                if (event.kind() == AgentMacroKind.CODE_LINK) {
                    settle(event);
                } else {
                    afterFile(event);
                }
            } catch (RuntimeException e) {
                log.warn("Dopięcie kodów po makrze {}", event.jobId(), e);
            }
        });
    }

    /**
     * Wynik każdego kodu z podsumowania makra; kod, o którym makro nic nie napisało, czeka na „Ponów”. Po dopięciu
     * choć jednego kodu serwer zleca pobranie multikodów z Mercalys: zlecenia potwierdzą się same, a kolektor pobierze
     * nową bazę z nowymi kodami (wersja jego danych to skrót ostatnich importów).
     */
    void settle(AgentMacroService.MacroEnded event) {
        boolean[] linked = {false};
        List<UUID> linkedIds = new ArrayList<>();
        Map<UUID, String> failedIds = new LinkedHashMap<>();
        boolean changed = Boolean.TRUE.equals(transaction.execute(status -> {
            List<ProductCodeLink> found = links.findByJobId(event.jobId());
            if (found.isEmpty()) {
                return false;
            }
            String message = jobs.findById(event.jobId()).map(AgentMacroJob::getResultMessage).orElse(null);
            Map<String, ProductCodeLinkMacro.Result> outcomes = ProductCodeLinkMacro.outcomes(message);
            Map<String, String> priorities = ProductCodeLinkMacro.newPriorities(message);
            for (ProductCodeLink link : found) {
                ProductCodeLinkMacro.Result result = outcomes.get(ProductCodeLinkMacro.key(link.getEan()));
                if (result == null) {
                    link.released(unfinished(event.status()));
                    failedIds.put(link.getId(), link.getFailure());
                } else {
                    switch (result.outcome()) {
                        case REMOVED -> {
                            link.linked();
                            linked[0] = true;
                            linkedIds.add(link.getId());
                            mainCode(link, link.getItm8(), priorities.get(ProductCodeLinkMacro.key(link.getEan())));
                        }
                        case LINKED -> {
                            link.linked();
                            mainCode(link, link.getMovedFromItm8(),
                                    priorities.get(ProductCodeLinkMacro.key(link.getEan())));
                            linked[0] = true;
                            linkedIds.add(link.getId());
                        }
                        case NO_ARTICLE -> {
                            if (link.getArticleEan() != null) {
                                link.failed("Nowego artykułu nie ma jeszcze w Mercalys. Ponów, gdy się założy");
                                failedIds.put(link.getId(), link.getFailure());
                                break;
                            }
                            link.noArticle();
                            failedIds.put(link.getId(), "Karta artykułu w Mercalys była pusta");
                        }
                        case SKIPPED -> {
                            link.failed(result.reason() == null ? "Makro pominęło ten kod" : result.reason());
                            failedIds.put(link.getId(), link.getFailure());
                        }
                    }
                }
            }
            return true;
        }));
        if (changed) {
            live.publish(event.storeId(), TOPIC, Map.of());
            events.publishEvent(new ProductCodeLinkService.Settled(event.storeId(), linkedIds, failedIds));
        }
        if (linked[0]) {
            try {
                dataUpdates.productCodes(event.storeId(), event.jobId());
            } catch (ApiException e) {
                log.info("Multikody po dopięciu kodów w sklepie {} nie ruszyły: {}", event.storeId(), e.getMessage());
            }
        }
    }

    /** Karta nie otworzy się już po usuniętym kodzie: następne makra mają iść po nowym priorytetowym. */
    private void mainCode(ProductCodeLink link, String itm8, String newPriority) {
        if (newPriority == null || itm8 == null) {
            return;
        }
        products.findByStoreIdAndItm8(link.getStoreId(), itm8)
                .filter(product -> ProductCodeLinkMacro.key(product.getEan())
                        .equals(ProductCodeLinkMacro.key(link.getEan())))
                .ifPresent(product -> product.priorityMoved(PendingProduct.thirteen(newPriority)));
    }

    private static String unfinished(AgentMacroStatus status) {
        return switch (status) {
            case CANCELLED -> "Makro anulowane przed tym kodem";
            case NO_COMPUTER -> "Żaden komputer sklepu nie był wolny";
            case DONE -> "Makro skończyło się bez tego kodu";
            default -> "Makro przerwane przed tym kodem (protokół w Agencie sklepu)";
        };
    }

    private void afterFile(AgentMacroService.MacroEnded event) {
        List<UUID> ids = links.findIdsByFileJob(event.jobId());
        if (ids.isEmpty()) {
            return;
        }
        UUID userId = transaction.execute(status -> {
            UUID by = null;
            for (ProductCodeLink link : links.findAllById(ids)) {
                if (event.status() == AgentMacroStatus.DONE) {
                    link.articleLoaded();
                    by = link.getCreatedBy() == null ? by : link.getCreatedBy().getId();
                } else {
                    link.failed("Makro nowych artykułów nie wczytało artykułu: " + switch (event.status()) {
                        case CANCELLED -> "anulowane";
                        case NO_COMPUTER -> "żaden komputer sklepu nie był wolny";
                        default -> "błąd (protokół w Agencie sklepu)";
                    });
                }
            }
            return by;
        });
        if (event.status() == AgentMacroStatus.DONE) {
            start(event.storeId(), userId);
        } else {
            live.publish(event.storeId(), TOPIC, Map.of());
        }
    }

    /** Formularz cen artykułu, którego karta w Mercalys była pusta. */
    public CodeLinkArticleDraft articleDraft(UUID storeId, UUID id) {
        return transaction.execute(status -> {
            ProductCodeLink link = missingArticle(storeId, id);
            Product product = product(storeId, link);
            Supplier supplier = supplier(storeId).orElse(null);
            List<CodeLinkArticleDraft.Sibling> siblings = List.of();
            UUID newest = imports.findNewestReportIds(storeId, Limit.of(1)).stream().findFirst().orElse(null);
            if (newest != null && product.getBrand() != null && !product.getBrand().isBlank()) {
                siblings = products.findBrandSiblings(storeId, product.getBrand().strip(), newest, product.getItm8(),
                        Limit.of(SIBLING_LIMIT)).stream()
                        .map(other -> new CodeLinkArticleDraft.Sibling(other.getItm8(), other.getName(),
                                other.getPurchasePrice(), other.getSalePrice()))
                        .toList();
            }
            return new CodeLinkArticleDraft(product.getItm8(), product.getEan(), product.getName(),
                    product.getBrand(), vat(product), product.getPurchasePrice(), product.getSalePrice(),
                    supplier == null ? null : ARTICLE_SUPPLIER, supplier == null ? null : supplier.getName(),
                    siblings);
        });
    }

    /** Plik CADBEZP z artykułem na dostawcę 538 i cenami od pracownika; wczytuje go makro nowych artykułów. */
    public ProductCodeLinkResponse createArticle(UUID storeId, UUID id, CodeLinkArticleRequest request,
            UUID userId) {
        if (!agents.enabled(storeId)) {
            throw ApiException.conflict("Sklep nie ma włączonego agenta, więc serwer nie zapisze pliku na komputerze "
                    + "sklepu. Załóż artykuł we Wprowadzaniu danych");
        }
        transaction.executeWithoutResult(status -> {
            ProductCodeLink link = missingArticle(storeId, id);
            if (link.getFileItemId() != null && link.getFailure() == null) {
                throw ApiException.conflict("Ten artykuł jest już zakładany");
            }
            Product product = product(storeId, link);
            Supplier supplier = supplier(storeId).orElseThrow(() -> ApiException.conflict("Na liście dostawców "
                    + "sklepu nie ma dostawcy " + ARTICLE_SUPPLIER + ". Wgraj listę dostawców"));
            BigDecimal vat = vat(product);
            if (vat == null) {
                throw ApiException.conflict("Artykuł ma w kartotece stawkę VAT, której plik nie obsługuje. Załóż go "
                        + "we Wprowadzaniu danych");
            }
            String code = programCode(product.getEan());
            DataEntryService.ExportFile file = productFiles.file(storeId, new ProductFileRequest(supplier.getId(),
                    null, null, "DOPIECIE " + ProductCodeLinkMacro.key(code), List.of(new ProductFileRequest.Row(code,
                            product.getName(), product.getBrand(), product.getUnit(), product.getNetContent(),
                            request.purchasePrice(), vat, request.salePrice(), product.getSubfamilyCode(), null,
                            null, null))));
            UUID item = fileQueue.add(storeId, DefaultFolders.PRODUCT_FILE, FILE_LABEL, "dopiecie-kodu:" + id,
                    "Artykuł do dopięcia kodu: " + product.getName(), file.fileName(), file.content(), userId).id();
            link.articleQueued(item, request.purchasePrice(), request.salePrice());
        });
        live.publish(storeId, TOPIC, Map.of());
        return codeLinks.get(storeId, id);
    }

    private ProductCodeLink missingArticle(UUID storeId, UUID id) {
        ProductCodeLink link = active(storeId, id);
        if (link.getNoArticleAt() == null || link.getDoneAt() != null) {
            throw ApiException.conflict("Ten kod nie czeka na założenie artykułu");
        }
        return link;
    }

    private Product product(UUID storeId, ProductCodeLink link) {
        return products.findByStoreIdAndItm8(storeId, link.getItm8())
                .orElseThrow(() -> ApiException.notFound("W kartotece nie ma artykułu " + link.getItm8()));
    }

    private Optional<Supplier> supplier(UUID storeId) {
        return suppliers.findImported(storeId).stream()
                .filter(supplier -> supplier.getCode() != null
                        && ARTICLE_SUPPLIER.equals(supplier.getCode().strip().replaceFirst("^0+(?=.)", "")))
                .findFirst();
    }

    private static BigDecimal vat(Product product) {
        return product.getVatCode() == null ? null : VAT_BY_CODE.get(product.getVatCode().intValue());
    }

    /** Kod jak na opakowaniu: EAN-8 ma 8 cyfr, dłuższe 13. */
    private static String programCode(String ean) {
        String digits = ean.replaceFirst("^0+", "");
        int length = digits.length() <= SHORT_EAN_LENGTH ? SHORT_EAN_LENGTH : EAN_LENGTH;
        return "0".repeat(length - digits.length()) + digits;
    }

    private ProductCodeLink active(UUID storeId, UUID id) {
        ProductCodeLink link = links.findByIdAndStoreId(id, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego zlecenia dopięcia kodu"));
        if (link.getCancelledAt() != null) {
            throw ApiException.conflict("To zlecenie jest anulowane");
        }
        return link;
    }
}
