package com.intermanage.backend.pricecheck.service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.text.Collator;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.HeavyQueries;
import com.intermanage.backend.common.component.PairEan;
import com.intermanage.backend.common.component.ReportPeriod;
import com.intermanage.backend.common.component.ReportText;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.dto.LinkedKsefInvoice;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.repository.DocumentLineRepository;
import com.intermanage.backend.document.repository.DocumentRepository;
import com.intermanage.backend.document.service.DocumentKsefLinkService;
import com.intermanage.backend.document.service.DocumentService;
import com.intermanage.backend.ksef.service.KsefInvoiceService;
import com.intermanage.backend.ksef.service.KsefSupplierAccessService;
import com.intermanage.backend.leaflet.repository.PromoLeafletLineRepository;
import com.intermanage.backend.pricecheck.dto.PurchasePriceComparison;
import com.intermanage.backend.pricecheck.repository.ShelfPriceRepository;
import com.intermanage.backend.product.dto.ArticleLinks;
import com.intermanage.backend.product.service.ArticleStoreLinkService;
import com.intermanage.backend.store.dto.StoreSummary;
import com.intermanage.backend.store.service.StoreService;

/**
 * Artykuły w sklepach użytkownika: cena sprzedaży (zwykła i promocja spoza gazetki) i ceny zakupu netto z przyjęć PZ okresu (z bonu, bez korekt), w każdym sklepie
 * wszystkie różne ceny od najniższej. Towar łączy się między sklepami po wspólnym EAN-ie (główny z kartoteki albo
 * multikod), a towar wagowy (rejony
 * {@link #WEIGHTED_REGIONS}) i bez wspólnego EAN-u przez połączenia artykułów sklepów (jak raport lady).
 * <p>
 * Przyjęcia każdego sklepu czekają w pamięci {@value #CACHE_MINUTES} min (kolejne strony i filtry bez zapytań), a
 * łączenie artykułów liczy się przy każdym żądaniu, więc nowe połączenie działa od razu.
 */
@Service
public class PurchasePriceComparisonService {

    public static final int MAX_DAYS = ReportPeriod.MAX_DAYS;
    public static final int MAX_LIMIT = 200;
    /** Rejony towaru wagowego: kody wagi są w każdym sklepie inne, więc towar łączy się ręcznie. */
    public static final Set<String> WEIGHTED_REGIONS = Set.of("32", "33", "34", "35");
    private static final int CACHE_MINUTES = 5;
    private static final int CACHE_SIZE = 64;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal ONE_ZLOTY = BigDecimal.ONE;
    private static final MathContext UNIT_MATH = MathContext.DECIMAL64;
    /** Typowe wielopaki: cena sklepu tyle razy wyższa od najniższej to zwykle inne opakowanie, nie drożej. */
    private static final int[] PACK_SIZES = {2, 3, 4, 5, 6, 8, 10, 12, 16, 20, 24};
    private static final BigDecimal PACK_TOLERANCE = new BigDecimal("0.05");
    /**
     * Dostawa co najmniej tyle razy tańsza od mediany dostaw artykułu w sklepie (np. 0,41 zł przy 3,59 zł: gratis
     * rozpisany na bonie, wyprzedaż krótkiego terminu, błąd) jest nietypowa i nie liczy się do porównania sklepów.
     */
    static final BigDecimal OUTLIER_RATIO = BigDecimal.valueOf(3);
    /** Dostawca bazy: nazwa z bonu zaczyna się od SCAPR (SCAPR POLSKA, CNUF88110, IMC, DDD). */
    private static final String BASE_SUPPLIER_PREFIX = "SCAPR";
    /** Kody dostawców bonów bazy (spożywka i alkohol): ich cena zmienia się w okresie (promocje, cennik). */
    private static final Set<String> BASE_SUPPLIER_CODES = Set.of("538", "88110");

    /** Które wiersze pokazać. */
    public enum View {
        /** Wszystkie kupione towary. */
        ALL,
        /** Kupione w co najmniej dwóch sklepach. */
        COMPARED,
        /** Kupione w co najmniej dwóch sklepach w różnych najniższych cenach. */
        DIFFERENT,
        /** Wagowe bez połączenia, których brakuje w części sklepów. */
        TO_LINK,
        /** Ceny sklepów różnią się mniej więcej całą wielokrotnością: do sprawdzenia opakowania. */
        PACK,
        /** Kupione tylko w jednym sklepie ({@link Request#onlyStore}; bez niego w którymkolwiek jednym). */
        ONLY
    }

    /** Towar z cadencier: artykuł choć jednego sklepu ma cenę z cadencier i jest na jego bieżącej liście. */
    public enum Cadencier {
        ALL, IN, OUT
    }

    public enum Sort {
        NAME, EAN, SPREAD
    }

    /**
     * Zakupy od których dostawców liczyć: wszystkie, bez bazy (SCAPR) albo wszystkie bez towarów, których różnica
     * wynika tylko z ceny bazy (538, 88110) w okresie ({@link RowData#baseDifference}).
     */
    public enum Suppliers {
        ALL, WITHOUT_SCAPR, WITHOUT_BASE_DIFFERENCES
    }

    /** {@code onlyStore}: sklep widoku {@link View#ONLY}, musi być w raporcie. */
    public record Request(LocalDate from, LocalDate to, List<UUID> stores, String query, List<String> nomenclatures,
            View view, UUID onlyStore, Cadencier cadencier, Suppliers suppliers, Sort sort, int offset, int limit) {
    }

    private final DocumentLineRepository lines;
    private final DocumentRepository documents;
    private final DocumentKsefLinkService invoiceLinks;
    private final DocumentService documentService;
    private final KsefInvoiceService ksefInvoices;
    private final KsefSupplierAccessService supplierAccess;
    private final ArticleStoreLinkService articleLinks;
    private final StoreService storeService;
    private final AppUserRepository users;
    private final ShelfPriceRepository shelfPrices;
    private final PromoLeafletLineRepository leafletLines;
    private final TransactionTemplate readOnly;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    /** Wczytywanie w toku: kolejne żądania z tym samym sklepem i okresem czekają na nie. */
    private final Map<String, CompletableFuture<StoreData>> loading = new ConcurrentHashMap<>();
    /** Wczytywanie przyjęć, ceny i faktury w limicie ciężkich zapytań (sklepy równolegle nie zabierają całej puli). */
    private final HeavyQueries heavy;

    public PurchasePriceComparisonService(DocumentLineRepository lines, DocumentRepository documents,
            DocumentKsefLinkService invoiceLinks, DocumentService documentService, KsefInvoiceService ksefInvoices,
            KsefSupplierAccessService supplierAccess, ArticleStoreLinkService articleLinks, StoreService storeService,
            AppUserRepository users, ShelfPriceRepository shelfPrices, PromoLeafletLineRepository leafletLines,
            PlatformTransactionManager transactions, HeavyQueries heavy) {
        this.heavy = heavy;
        this.lines = lines;
        this.documents = documents;
        this.invoiceLinks = invoiceLinks;
        this.documentService = documentService;
        this.ksefInvoices = ksefInvoices;
        this.supplierAccess = supplierAccess;
        this.articleLinks = articleLinks;
        this.storeService = storeService;
        this.users = users;
        this.shelfPrices = shelfPrices;
        this.leafletLines = leafletLines;
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
    }

    /** Bez transakcji na całe żądanie: sklepy wczytują się równolegle, każdy we własnej transakcji. */
    public PurchasePriceComparison report(UUID storeId, UUID userId, Request request) {
        checkPeriod(request.from(), request.to());
        List<StoreSummary> stores = stores(storeId, userId, request.stores());
        List<UUID> ids = stores.stream().map(StoreSummary::id).toList();
        UUID onlyStore = request.view() == View.ONLY ? request.onlyStore() : null;
        if (onlyStore != null && !ids.contains(onlyStore)) {
            throw ApiException.badRequest("Wybranego sklepu nie ma w raporcie");
        }
        List<RowData> rows = rows(ids, request.from(), request.to(),
                request.suppliers() == Suppliers.WITHOUT_SCAPR);

        List<String> words = words(request.query());
        List<String> codes = request.nomenclatures() == null ? List.of()
                : request.nomenclatures().stream().map(code -> code.replaceAll("\\D", "")).filter(c -> !c.isEmpty())
                        .toList();
        View view = request.view() == null ? View.ALL : request.view();
        Cadencier cadencier = request.cadencier() == null ? Cadencier.ALL : request.cadencier();
        boolean withoutBaseDifferences = request.suppliers() == Suppliers.WITHOUT_BASE_DIFFERENCES;
        List<RowData> filtered = rows.stream()
                .filter(row -> row.matches(words) && row.inNomenclature(codes) && row.inCadencier(cadencier)
                        && row.inView(view, ids.size(), onlyStore) && !(withoutBaseDifferences && row.baseDifference))
                .sorted(comparator(request.sort()))
                .toList();

        int limit = Math.clamp(request.limit(), 1, MAX_LIMIT);
        int offset = Math.clamp(request.offset(), 0, filtered.size());
        List<RowData> page = filtered.subList(offset, Math.min(filtered.size(), offset + limit));
        Map<UUID, LinkedKsefInvoice> invoices = invoices(page);
        Map<UUID, Map<String, Shelf>> shelves = shelves(ids, page);
        return new PurchasePriceComparison(request.from(), request.to(),
                stores.stream().map(store -> new PurchasePriceComparison.Store(store.id(), store.number(),
                        store.name())).toList(),
                filtered.size(), offset, offset + page.size() < filtered.size(),
                page.stream().map(row -> row.toDto(ids, invoices, shelves)).toList());
    }

    /**
     * Wszystkie wiersze z artykułem sklepu {@code storeId} z {@code itm8s} (bez stronicowania, filtrów i faktur), we
     * wszystkich sklepach użytkownika, bieżący pierwszy: dla okazji cenowych ({@link PriceOpportunityService}).
     */
    /**
     * Wczytuje przyjęcia sklepów raportu do pamięci (to samo wczytywanie co {@link #rowsOf}), żeby wołający mógł je
     * zacząć, zanim zna listę artykułów: późniejsze {@link #rowsOf} dołącza do wczytywania w toku.
     */
    void preload(UUID storeId, UUID userId, LocalDate from, LocalDate to) {
        checkPeriod(from, to);
        load(stores(storeId, userId, null).stream().map(StoreSummary::id).toList(), from, to);
    }

    PurchasePriceComparison rowsOf(UUID storeId, UUID userId, LocalDate from, LocalDate to, Set<String> itm8s) {
        checkPeriod(from, to);
        List<StoreSummary> stores = stores(storeId, userId, null);
        List<UUID> ids = stores.stream().map(StoreSummary::id).toList();
        List<RowData> rows = rows(ids, from, to, false).stream()
                .filter(row -> {
                    String itm8 = row.catalogItm8(storeId);
                    return itm8 != null && itm8s.contains(itm8);
                })
                .toList();
        Map<UUID, Map<String, Shelf>> shelves = shelves(ids, rows);
        Map<UUID, LinkedKsefInvoice> invoices = invoices(rows);
        return new PurchasePriceComparison(from, to,
                stores.stream().map(store -> new PurchasePriceComparison.Store(store.id(), store.number(),
                        store.name())).toList(),
                rows.size(), 0, false, rows.stream().map(row -> row.toDto(ids, invoices, shelves)).toList());
    }

    /**
     * Artykuły do połączenia z artykułem {@code itm8} sklepu {@code sourceStoreId}: w każdym sklepie raportu, w którym
     * wiersz tego artykułu nie ma odpowiednika, artykuły kupione w okresie bez odpowiednika w sklepie źródłowym.
     */
    public List<PurchasePriceComparison.LinkTarget> linkCandidates(UUID storeId, UUID userId, LocalDate from,
            LocalDate to, List<UUID> storeIds, UUID sourceStoreId, String itm8) {
        checkPeriod(from, to);
        List<UUID> ids = stores(storeId, userId, storeIds).stream().map(StoreSummary::id).toList();
        if (!ids.contains(sourceStoreId)) {
            throw ApiException.badRequest("Sklepu artykułu nie ma w raporcie");
        }
        String code = padItm8(itm8);
        List<RowData> rows = rows(ids, from, to, false);
        RowData source = rows.stream()
                .filter(row -> row.articles.containsKey(sourceStoreId)
                        && row.articles.get(sourceStoreId).itm8.equals(code)
                        && row.articles.get(sourceStoreId).incarnation == null)
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono artykułu w raporcie"));
        Collator collator = collator();
        List<PurchasePriceComparison.LinkTarget> targets = new ArrayList<>();
        for (UUID target : ids) {
            if (target.equals(sourceStoreId) || source.articles.containsKey(target)) {
                continue;
            }
            List<PurchasePriceComparison.LinkCandidate> candidates = rows.stream()
                    .filter(row -> row.articles.containsKey(target) && !row.articles.containsKey(sourceStoreId))
                    .map(row -> row.articles.get(target))
                    .filter(article -> article.incarnation == null)
                    .sorted(Comparator.comparing((Article article) -> Objects.requireNonNullElse(article.name, ""),
                            collator))
                    .map(Article::candidate)
                    .toList();
            targets.add(new PurchasePriceComparison.LinkTarget(target, candidates));
        }
        return targets;
    }

    /** Bon dostawy przyjęcia PZ ze sklepu raportu (PDF). */
    public DocumentService.ExportFile deliveryNote(UUID storeId, UUID userId, UUID documentStoreId, UUID documentId) {
        stores(storeId, userId, List.of(documentStoreId));
        return documentService.deliveryNote(documentStoreId, "pz", documentId, userId);
    }

    /** Faktura KSeF przyjęcia PZ ze sklepu raportu (PDF z XML). */
    public KsefInvoiceService.ExportFile invoice(UUID storeId, UUID userId, UUID documentStoreId, UUID documentId) {
        stores(storeId, userId, List.of(documentStoreId));
        UUID invoiceId = readOnly.execute(status -> {
            Document document = documents.findById(documentId)
                    .filter(found -> found.getType() == DocumentType.PZ
                            && found.getStore().getId().equals(documentStoreId))
                    .orElseThrow(() -> ApiException.notFound("Nie znaleziono przyjęcia"));
            LinkedKsefInvoice found = invoiceOf(invoiceLinks.invoicesOf(documentStoreId, List.of(document))
                    .getOrDefault(documentId, List.of()));
            if (found == null) {
                throw ApiException.notFound("Przyjęcie nie ma faktury KSeF");
            }
            return found.id();
        });
        supplierAccess.requireReadable(userId, documentStoreId, invoiceId);
        return ksefInvoices.pdf(documentStoreId, invoiceId);
    }

    private static void checkPeriod(LocalDate from, LocalDate to) {
        if (from == null || to == null || from.isAfter(to)) {
            throw ApiException.badRequest("Nieprawidłowy okres");
        }
        if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAYS) {
            throw ApiException.badRequest("Okres może mieć najwyżej 5 lat");
        }
    }

    /** Sklepy raportu: dostępne użytkownikowi (bez wyboru wszystkie), bieżący pierwszy. Cudzy sklep = 403. */
    private List<StoreSummary> stores(UUID storeId, UUID userId, List<UUID> storeIds) {
        List<StoreSummary> accessible = readOnly.execute(status -> {
            AppUser user = users.findById(userId).orElseThrow(() -> ApiException.forbidden("Brak dostępu"));
            return storeService.accessibleStores(user);
        });
        List<StoreSummary> selected = accessible;
        if (storeIds != null && !storeIds.isEmpty()) {
            Set<UUID> wanted = Set.copyOf(storeIds);
            selected = accessible.stream().filter(store -> wanted.contains(store.id())).toList();
            if (selected.size() != wanted.size()) {
                throw ApiException.forbidden("Brak dostępu do wybranego sklepu");
            }
        }
        List<StoreSummary> ordered = new ArrayList<>(selected);
        ordered.sort(Comparator.comparing((StoreSummary store) -> !store.id().equals(storeId)));
        return ordered;
    }

    /**
     * Wiersze towarów. Artykuły sklepów są jednym towarem, gdy mają wspólny EAN (główny z kartoteki albo multikod),
     * są połączone ręcznie, a bez żadnego używalnego EAN-u ten sam krajowy ITM8 (lokalny {@code 99…} jest w każdym
     * sklepie innym towarem). Multikod wspólny dla kilku artykułów jednego sklepu (np. kod kartonu kilku smaków)
     * nie łączy; główny EAN łączy zawsze. Multikod z liczbą sztuk (4-pak) łączy z przelicznikiem: cena sklepu, który
     * przyjmuje 4-pak jako jedną sztukę, jest w wierszu dzielona przez 4 ({@link Units}). {@code withoutScapr}: bez
     * przyjęć od bazy, więc towar kupiony tylko w bazie wypada z raportu.
     */
    private List<RowData> rows(List<UUID> storeIds, LocalDate from, LocalDate to, boolean withoutScapr) {
        Map<UUID, StoreData> raw = load(storeIds, from, to);
        ArticleLinks links = articleLinks.between(storeIds);
        Units units = new Units();
        Map<String, Article> articles = new LinkedHashMap<>();
        for (UUID storeId : storeIds) {
            StoreData data = raw.get(storeId);
            for (Line line : data.lines) {
                if (withoutScapr && line.fromScapr()) {
                    continue;
                }
                // Towar spoza kartoteki (inne wcielenie ITM8 albo ITM8, którego kartoteka nie zna) to osobny artykuł:
                // łączy się oficjalnym EAN-em z linii, bez kodów i połączeń artykułu z tym ITM8; ITM8 spoza kartoteki
                // (nie lokalny) bez EAN-u jeszcze tym samym ITM8 w innych sklepach.
                String node = storeId + "|" + line.itm8 + (line.incarnation == null ? "" : "|" + line.incarnation);
                Article article = articles.get(node);
                if (article == null) {
                    Map<String, BigDecimal> codes = line.incarnation == null ? data.codesOf(line.itm8, line.ean)
                            : lineCode(line.ean);
                    article = new Article(storeId, line, codes.keySet());
                    articles.put(node, article);
                    units.find(node);
                    article.linkId = line.incarnation == null ? links.linkId(storeId, line.itm8) : null;
                    boolean national = !line.formerCode && !line.itm8.replaceFirst("^0+", "").startsWith("99");
                    // Ten sam krajowy ITM8 z kartoteki to ta sama sztuka w każdym sklepie, więc łączy się przed
                    // multikodami: sprzeczne opakowanie kodu (wiaderko 6 kg jako 6 szt. w jednym sklepie, 1 szt.
                    // w drugim) nie przeliczy wtedy cen innego sklepu, tylko oznaczy wiersz jako podejrzany.
                    if (article.linkId == null && national && line.incarnation == null) {
                        units.union(node, "I|" + line.itm8, BigDecimal.ONE);
                    }
                    // Opakowanie z EAN-em = tyle sztuk artykułu.
                    codes.forEach((ean, pack) -> units.union(node, "E|" + ean, pack));
                    if (article.linkId != null) {
                        units.union(node, "L|" + links.key(storeId, line.itm8), BigDecimal.ONE);
                    } else if (codes.isEmpty() && national && line.incarnation != null) {
                        units.union(node, "I|" + line.itm8, BigDecimal.ONE);
                    }
                }
                article.lines.add(line);
            }
        }
        Map<String, RowData> rows = new LinkedHashMap<>();
        for (Map.Entry<String, Article> entry : articles.entrySet()) {
            Article article = entry.getValue();
            BigDecimal weight = units.weight(entry.getKey());
            article.lines.forEach(line -> article.deliveries.add(new Delivered(line, weight)));
            String root = units.find(entry.getKey());
            RowData row = rows.computeIfAbsent(root, key -> new RowData());
            row.unitConflict |= units.conflicted(root);
            // Dwa artykuły jednego sklepu w wierszu (np. stary i nowy ITM8 z tym samym EAN-em): przyjęcia razem.
            Article current = row.articles.putIfAbsent(article.storeId, article);
            if (current != null) {
                current.deliveries.addAll(article.deliveries);
                current.eans.addAll(article.eans);
            } else {
                article.weight = weight;
            }
            row.linked |= article.linkId != null;
        }
        for (RowData row : rows.values()) {
            if (row.linked) {
                for (Article article : List.copyOf(row.articles.values())) {
                    if (article.linkId == null) {
                        continue;
                    }
                    String groupKey = links.key(article.storeId, article.itm8);
                    for (UUID storeId : storeIds) {
                        String member = links.member(groupKey, storeId);
                        if (member != null && !row.memberItm8.containsKey(storeId)) {
                            row.linkIds.put(storeId, links.linkId(storeId, member));
                            row.memberItm8.put(storeId, member);
                        }
                    }
                }
            }
            row.finish(storeIds);
        }
        return new ArrayList<>(rows.values());
    }

    /**
     * Grupy towarów z jednostkami (union-find z wagami): waga węzła to jego jednostka wyrażona w jednostkach korzenia
     * grupy. Węzły to artykuły sklepów („sklep|ITM8”, jednostka = sztuka z przyjęcia) i kody (EAN, połączenie, ITM8;
     * jednostka = opakowanie z tym kodem). Sprzeczny przelicznik w już połączonej grupie jest pomijany i zapisany
     * ({@link #conflicted}): wiersz dostaje wtedy podejrzane opakowanie.
     */
    static final class Units {
        private static final BigDecimal CONFLICT_TOLERANCE = new BigDecimal("0.02");

        private final Map<String, String> parent = new HashMap<>();
        private final Map<String, BigDecimal> weights = new HashMap<>();
        /** Węzły, przy których kod dał inny przelicznik niż już połączona grupa (sprawdzane po korzeniu). */
        private final List<String> conflicts = new ArrayList<>();

        String find(String node) {
            parent.putIfAbsent(node, node);
            weights.putIfAbsent(node, BigDecimal.ONE);
            List<String> path = new ArrayList<>();
            String current = node;
            while (!parent.get(current).equals(current)) {
                path.add(current);
                current = parent.get(current);
            }
            String root = current;
            for (int i = path.size() - 1; i >= 0; i--) {
                String child = path.get(i);
                String above = parent.get(child);
                if (!above.equals(root)) {
                    weights.put(child, weights.get(child).multiply(weights.get(above), UNIT_MATH));
                }
                parent.put(child, root);
            }
            return root;
        }

        /** Jednostka węzła w jednostkach korzenia jego grupy. */
        BigDecimal weight(String node) {
            find(node);
            return weights.get(node);
        }

        /** Grupa korzenia {@code root} dostała sprzeczny przelicznik. */
        boolean conflicted(String root) {
            for (String node : conflicts) {
                if (find(node).equals(root)) {
                    return true;
                }
            }
            return false;
        }

        /** Jednostka {@code b} = {@code ratio} jednostek {@code a}. */
        void union(String a, String b, BigDecimal ratio) {
            String rootA = find(a);
            String rootB = find(b);
            if (rootA.equals(rootB)) {
                // Ta sama grupa innym kodem: przelicznik ma się zgadzać (do 2%), inaczej dane sklepów są sprzeczne.
                BigDecimal expected = ratio.multiply(weights.get(a), UNIT_MATH);
                BigDecimal actual = weights.get(b);
                if (expected.subtract(actual).abs().compareTo(actual.multiply(CONFLICT_TOLERANCE)) > 0) {
                    conflicts.add(a);
                }
                return;
            }
            parent.put(rootB, rootA);
            weights.put(rootB, ratio.multiply(weights.get(a), UNIT_MATH).divide(weights.get(b), UNIT_MATH));
        }
    }

    private static Comparator<RowData> comparator(Sort sort) {
        Collator collator = collator();
        Comparator<RowData> byName = Comparator.comparing(row -> Objects.requireNonNullElse(row.name, ""), collator);
        return switch (sort == null ? Sort.NAME : sort) {
            case NAME -> byName.thenComparing(row -> row.key);
            case EAN -> Comparator.comparing((RowData row) -> Objects.requireNonNullElse(row.ean, ""))
                    .thenComparing(byName);
            case SPREAD -> Comparator.comparing((RowData row) -> row.spread,
                    Comparator.nullsLast(Comparator.reverseOrder())).thenComparing(byName);
        };
    }

    private static Collator collator() {
        Collator collator = Collator.getInstance(Locale.forLanguageTag("pl-PL"));
        collator.setStrength(Collator.SECONDARY);
        return collator;
    }

    private static List<String> words(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        return Arrays.stream(ReportText.normalize(query).split(" ")).filter(word -> !word.isEmpty())
                .map(word -> word.replaceFirst("^0+(?=\\d)", "")).toList();
    }

    /** Faktura przyjęcia: jego własna (przypięta albo po numerze), nie faktura korekty. */
    private static LinkedKsefInvoice invoiceOf(List<LinkedKsefInvoice> invoices) {
        return invoices.stream().filter(invoice -> !invoice.correction() && invoice.viaCorrection() == null)
                .findFirst().orElse(null);
    }

    /** Faktury przyjęć ze strony raportu, sklep po sklepie. */
    private Map<UUID, LinkedKsefInvoice> invoices(List<RowData> page) {
        Map<UUID, Set<UUID>> byStore = new HashMap<>();
        for (RowData row : page) {
            row.articles.forEach((storeId, article) -> article.deliveries.forEach(delivered -> byStore
                    .computeIfAbsent(storeId, id -> new HashSet<>()).add(delivered.line().documentId)));
        }
        if (byStore.isEmpty()) {
            return Map.of();
        }
        Map<UUID, LinkedKsefInvoice> result = new HashMap<>();
        heavy.run(() -> readOnly.execute(status -> {
            byStore.forEach((storeId, ids) -> {
                List<Document> found = documents.findAllById(ids);
                invoiceLinks.invoicesOf(storeId, found).forEach((documentId, linked) -> {
                    LinkedKsefInvoice invoice = invoiceOf(linked);
                    if (invoice != null) {
                        result.put(documentId, invoice);
                    }
                });
            });
            return null;
        }));
        return result;
    }

    /** Cena sprzedaży artykułu w sklepie; {@code promo} tylko spoza gazetki. */
    private record Shelf(BigDecimal price, PurchasePriceComparison.Promo promo) {
    }

    /**
     * Ceny sprzedaży artykułów strony, prosto z bazy (bez pamięci przyjęć), więc zmiana ceny jest widoczna od razu.
     * Promocja artykułu, który jest dziś w gazetce sklepu, jest pomijana, jak w raporcie aktualnych promocji.
     */
    private Map<UUID, Map<String, Shelf>> shelves(List<UUID> storeIds, List<RowData> page) {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        Map<UUID, Map<String, Shelf>> result = new HashMap<>();
        heavy.run(() -> readOnly.execute(status -> {
            for (UUID storeId : storeIds) {
                String[] itm8s = page.stream().map(row -> row.catalogItm8(storeId)).filter(Objects::nonNull)
                        .distinct().toArray(String[]::new);
                if (itm8s.length == 0) {
                    continue;
                }
                List<ShelfPriceRepository.ShelfPrice> prices = shelfPrices.findShelfPrices(storeId, itm8s, today);
                Set<String> leaflet = inLeaflet(storeId, prices.stream()
                        .filter(PurchasePriceComparisonService::promoted)
                        .map(ShelfPriceRepository.ShelfPrice::getItm8).toArray(String[]::new), today);
                Map<String, Shelf> shelf = new HashMap<>();
                for (ShelfPriceRepository.ShelfPrice price : prices) {
                    shelf.put(price.getItm8(), new Shelf(price.getRegularPrice(),
                            promoted(price) && !leaflet.contains(price.getItm8())
                                    ? new PurchasePriceComparison.Promo(price.getPromoPrice(), price.getPromoFrom(),
                                            price.getPromoTo())
                                    : null));
                }
                result.put(storeId, shelf);
            }
            return null;
        }));
        return result;
    }

    private static boolean promoted(ShelfPriceRepository.ShelfPrice price) {
        return price.getPromoPrice() != null && price.getPromoPrice().signum() > 0
                && price.getPromoPrice().compareTo(price.getRegularPrice()) < 0;
    }

    /** Artykuły z promocją, które są {@code today} w gazetce sklepu. */
    private Set<String> inLeaflet(UUID storeId, String[] itm8s, LocalDate today) {
        if (itm8s.length == 0) {
            return Set.of();
        }
        List<PromoLeafletLineRepository.ArticleLine> found = leafletLines.findArticleLines(storeId, itm8s);
        Set<UUID> current = leafletLines
                .findAllById(found.stream().map(PromoLeafletLineRepository.ArticleLine::getLineId).distinct().toList())
                .stream().filter(line -> !line.getDateFrom().isAfter(today) && !line.getDateTo().isBefore(today))
                .map(line -> line.getId()).collect(Collectors.toSet());
        return found.stream().filter(line -> current.contains(line.getLineId()))
                .map(PromoLeafletLineRepository.ArticleLine::getItm8).collect(Collectors.toSet());
    }

    private Map<UUID, StoreData> load(List<UUID> storeIds, LocalDate from, LocalDate to) {
        Map<UUID, StoreData> result = new HashMap<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Map<UUID, Future<StoreData>> futures = new LinkedHashMap<>();
            for (UUID storeId : storeIds) {
                futures.put(storeId, pool.submit(() -> raw(storeId, from, to)));
            }
            for (Map.Entry<UUID, Future<StoreData>> entry : futures.entrySet()) {
                result.put(entry.getKey(), entry.getValue().get());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(e.getCause());
        }
        return result;
    }

    /** Przyjęcia i EAN-y artykułów sklepu, z pamięci albo z bazy; to samo wczytywanie w toku jest wspólne. */
    private StoreData raw(UUID storeId, LocalDate from, LocalDate to) {
        String key = storeId + "|" + from + "|" + to;
        Instant now = Instant.now();
        Cached cached = cache.get(key);
        if (cached != null && cached.at.plus(Duration.ofMinutes(CACHE_MINUTES)).isAfter(now)) {
            return cached.data;
        }
        CompletableFuture<StoreData> mine = new CompletableFuture<>();
        CompletableFuture<StoreData> running = loading.putIfAbsent(key, mine);
        if (running != null) {
            try {
                return running.join();
            } catch (CompletionException e) {
                if (e.getCause() instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw e;
            }
        }
        try {
            StoreData loaded = heavy.run(() -> readOnly.execute(status -> {
                lines.disableJit();
                List<Line> delivered = lines
                        .findDeliveryPrices(storeId, from.atStartOfDay(), to.plusDays(1).atStartOfDay()).stream()
                        .map(Line::of).toList();
                // EAN-y tylko artykułów z kartoteki z przyjęć okresu (towar spoza niej łączy się kodem z linii).
                String itm8s = delivered.stream().filter(line -> line.incarnation == null).map(Line::itm8)
                        .distinct().collect(Collectors.joining(","));
                return StoreData.of(delivered, itm8s.isEmpty() ? List.of() : lines.findArticleEans(storeId, itm8s));
            }));
            if (cache.size() >= CACHE_SIZE) {
                cache.entrySet().removeIf(entry -> entry.getValue().at
                        .plus(Duration.ofMinutes(CACHE_MINUTES)).isBefore(now));
                if (cache.size() >= CACHE_SIZE) {
                    cache.clear();
                }
            }
            cache.put(key, new Cached(loaded, Instant.now()));
            mine.complete(loaded);
            return loaded;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            loading.remove(key, mine);
        }
    }

    /** Oficjalny EAN linii jako jedyny kod łączenia (1 szt.); kod sklepu nie łączy. */
    private static Map<String, BigDecimal> lineCode(String ean) {
        String code = PairEan.of(ean);
        return code == null ? Map.of() : Map.of(code, BigDecimal.ONE);
    }

    private static String padItm8(String itm8) {
        String digits = itm8 == null ? "" : itm8.strip();
        return "0".repeat(Math.max(0, 13 - digits.length())) + digits;
    }

    /**
     * Cena, po której przyjęcia są „tą samą ceną”: do grosza, a poniżej złotówki do 4 miejsc (drobne artykuły
     * różnią się ułamkami grosza).
     */
    static BigDecimal priceGroup(BigDecimal price) {
        return price.compareTo(ONE_ZLOTY) >= 0 ? price.setScale(2, RoundingMode.HALF_UP)
                : price.setScale(4, RoundingMode.HALF_UP);
    }

    /**
     * Czy najniższe ceny sklepów różnią się mniej więcej całą wielokrotnością ({@link #PACK_SIZES}, ±
     * {@link #PACK_TOLERANCE}): wtedy sklepy najpewniej przyjmują towar w innym opakowaniu (4-pak i sztuka), a nie
     * kupują drożej.
     */
    static boolean packSuspect(List<BigDecimal> lowest) {
        if (lowest.size() < 2) {
            return false;
        }
        BigDecimal min = lowest.stream().min(Comparator.naturalOrder()).orElseThrow();
        if (min.signum() <= 0) {
            return false;
        }
        for (BigDecimal price : lowest) {
            BigDecimal ratio = price.divide(min, 6, RoundingMode.HALF_UP);
            for (int size : PACK_SIZES) {
                BigDecimal pack = BigDecimal.valueOf(size);
                if (ratio.subtract(pack).abs().compareTo(pack.multiply(PACK_TOLERANCE)) <= 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private record Cached(StoreData data, Instant at) {
    }

    /**
     * Przyjęcia sklepu z okresu i obowiązujące EAN-y jego artykułów z liczbą sztuk w opakowaniu. {@code ambiguous}:
     * EAN-y wspólne dla kilku artykułów sklepu (np. kod kartonu kilku smaków), które nie łączą sklepów (główny EAN
     * artykułu łączy zawsze).
     */
    private record StoreData(List<Line> lines, Map<String, Map<String, BigDecimal>> eans, Set<String> ambiguous) {

        static StoreData of(List<Line> lines, List<DocumentLineRepository.ArticleEan> pairs) {
            Set<String> delivered = new HashSet<>();
            lines.forEach(line -> delivered.add(line.itm8));
            Map<String, Map<String, BigDecimal>> eans = new HashMap<>();
            Map<String, Set<String>> articlesOfEan = new HashMap<>();
            for (DocumentLineRepository.ArticleEan pair : pairs) {
                String ean = PairEan.of(pair.getEan());
                if (ean == null) {
                    continue;
                }
                articlesOfEan.computeIfAbsent(ean, code -> new HashSet<>()).add(pair.getItm8());
                if (delivered.contains(pair.getItm8())) {
                    BigDecimal pack = pair.getPack() == null || pair.getPack().signum() <= 0 ? BigDecimal.ONE
                            : pair.getPack();
                    // Ten sam kod z kartoteki (1 szt.) i z multikodów (4 szt.): liczy się opakowanie z multikodów.
                    eans.computeIfAbsent(pair.getItm8(), itm8 -> new HashMap<>())
                            .merge(ean, pack, (a, b) -> a.compareTo(BigDecimal.ONE) != 0 ? a : b);
                }
            }
            Set<String> ambiguous = new HashSet<>();
            articlesOfEan.forEach((ean, articles) -> {
                if (articles.size() > 1) {
                    ambiguous.add(ean);
                }
            });
            return new StoreData(lines, eans, ambiguous);
        }

        /** EAN-y artykułu, po których łączy się z innymi sklepami (główny i jednoznaczne multikody), z opakowaniem. */
        Map<String, BigDecimal> codesOf(String itm8, String mainEan) {
            Map<String, BigDecimal> known = eans.getOrDefault(itm8, Map.of());
            Map<String, BigDecimal> result = new HashMap<>();
            known.forEach((ean, pack) -> {
                if (!ambiguous.contains(ean)) {
                    result.put(ean, pack);
                }
            });
            String main = PairEan.of(mainEan);
            if (main != null) {
                result.putIfAbsent(main, known.getOrDefault(main, BigDecimal.ONE));
            }
            return result;
        }
    }

    /** Artykuł w przyjęciu PZ. */
    private record Line(String itm8, String incarnation, boolean formerCode, UUID documentId, String number, LocalDate date,
            String supplierCode, String supplierName, BigDecimal quantity, BigDecimal price, String ean, String name,
            String brand, String nomenclature, BigDecimal cadencierPrice) {

        static Line of(DocumentLineRepository.DeliveryPrice row) {
            return new Line(row.getItm8(), row.getIncarnation(), Boolean.TRUE.equals(row.getFormerCode()),
                    row.getDocumentId(), row.getDocumentNumber(),
                    row.getDocumentDate().toLocalDate(), row.getSupplierCode(), row.getSupplierName(),
                    row.getQuantity(), row.getPrice(), row.getEan(), row.getName(), row.getBrand(),
                    row.getNomenclature(),
                    row.getCadencierPrice());
        }

        boolean fromScapr() {
            return supplierName != null
                    && supplierName.strip().toUpperCase(Locale.ROOT).startsWith(BASE_SUPPLIER_PREFIX);
        }

        /** Przyjęcie od bazy po kodzie dostawcy (538, 88110; kod bywa z zerami wiodącymi). */
        boolean fromBase() {
            return supplierCode != null && BASE_SUPPLIER_CODES.contains(supplierCode.strip().replaceFirst("^0+", ""));
        }
    }

    /** Przyjęcie artykułu; {@code weight}: sztuka artykułu w jednostkach grupy ({@link Units}). */
    private record Delivered(Line line, BigDecimal weight) {

        /** Ile jednostek porównania (sztuk artykułu pierwszego sklepu) to jedna sztuka z tego przyjęcia. */
        BigDecimal factor(BigDecimal reference) {
            return weight.divide(reference, UNIT_MATH);
        }

        /** Cena za jednostkę porównania. */
        BigDecimal compared(BigDecimal reference) {
            return priceGroup(line.price.divide(factor(reference), UNIT_MATH));
        }
    }

    /** Mediana posortowanych cen; {@code null}, gdy jest mniej niż dwie. */
    static BigDecimal median(List<BigDecimal> sorted) {
        int size = sorted.size();
        if (size < 2) {
            return null;
        }
        return size % 2 == 1 ? sorted.get(size / 2)
                : sorted.get(size / 2 - 1).add(sorted.get(size / 2)).divide(BigDecimal.TWO, UNIT_MATH);
    }

    /** Ile sztuk porównania: 4, 0,25; bez zbędnych zer. */
    private static BigDecimal factorOf(BigDecimal factor) {
        return factor.setScale(3, RoundingMode.HALF_UP).stripTrailingZeros();
    }

    /** Artykuł sklepu w wierszu z jego przyjęciami. */
    private static final class Article {
        final UUID storeId;
        final String itm8;
        /** Towar spoza kartoteki (inne wcielenie ITM8 albo ITM8 spoza kartoteki); {@code null} = artykuł z kartoteki. */
        final String incarnation;
        /** ITM8 ma w kartotece inny towar: bez statystyk i łączenia. */
        final boolean formerCode;
        final String name;
        final String brand;
        final String ean;
        final String nomenclature;
        final BigDecimal cadencierPrice;
        /** EAN-y, po których artykuł łączy się z innymi sklepami. */
        final Set<String> eans;
        final List<Line> lines = new ArrayList<>();
        final List<Delivered> deliveries = new ArrayList<>();
        UUID linkId;
        BigDecimal weight = BigDecimal.ONE;
        BigDecimal reference = BigDecimal.ONE;
        BigDecimal lowest;
        /** Najniższa cena sklepu ({@link #lowest}) jest z przyjęcia od bazy (538, 88110). */
        boolean lowestFromBase;
        /** Mediana cen dostaw za jednostkę porównania (każda dostawa raz); {@code null} przy jednej dostawie. */
        BigDecimal median;

        Article(UUID storeId, Line line, Set<String> eans) {
            this.storeId = storeId;
            this.itm8 = line.itm8;
            this.incarnation = line.incarnation;
            this.formerCode = line.formerCode;
            this.name = line.name;
            this.brand = line.brand;
            this.ean = line.ean;
            this.nomenclature = line.nomenclature;
            this.cadencierPrice = line.cadencierPrice;
            this.eans = new HashSet<>(eans);
        }

        /** Najniższa cena za jednostkę porównania bez dostaw nietypowych (do porównań i filtrów). */
        void finish(BigDecimal reference) {
            this.reference = reference;
            deliveries.sort(Comparator.comparing((Delivered delivered) -> delivered.line.date).reversed()
                    .thenComparing(delivered -> delivered.line.number, Comparator.reverseOrder()));
            List<BigDecimal> prices = deliveries.stream().map(delivered -> delivered.compared(reference)).sorted()
                    .toList();
            median = median(prices);
            lowest = prices.stream().filter(price -> !outlier(price)).findFirst().orElse(null);
            lowestFromBase = lowest != null && deliveries.stream()
                    .anyMatch(delivered -> delivered.line.fromBase() && delivered.compared(reference).equals(lowest));
        }

        /** Cena co najmniej {@link #OUTLIER_RATIO} razy niższa od mediany dostaw sklepu (od dwóch dostaw). */
        boolean outlier(BigDecimal price) {
            return median != null && price.multiply(OUTLIER_RATIO).compareTo(median) < 0;
        }

        /** Sztuka artykułu w jednostkach porównania (4 = artykuł to 4-pak sztuki porównania). */
        BigDecimal factor() {
            return factorOf(weight.divide(reference, UNIT_MATH));
        }

        List<PurchasePriceComparison.Price> prices(Map<UUID, LinkedKsefInvoice> invoices) {
            Map<BigDecimal, List<PurchasePriceComparison.Delivery>> grouped = new TreeMap<>();
            for (Delivered delivered : deliveries) {
                Line line = delivered.line;
                LinkedKsefInvoice invoice = invoices.get(line.documentId);
                grouped.computeIfAbsent(delivered.compared(reference), price -> new ArrayList<>())
                        .add(new PurchasePriceComparison.Delivery(line.documentId, line.number, line.date,
                                line.supplierCode, line.supplierName, line.quantity, line.price,
                                factorOf(delivered.factor(reference)),
                                invoice == null ? null : invoice.id(),
                                invoice == null ? null : invoice.invoiceNumber()));
            }
            return grouped.entrySet().stream()
                    .map(entry -> new PurchasePriceComparison.Price(entry.getKey(), outlier(entry.getKey()),
                            entry.getValue()))
                    .toList();
        }

        PurchasePriceComparison.LinkCandidate candidate() {
            String code = ean == null ? null : ean.strip().replaceFirst("^0+(?=\\d)", "");
            String hint = (code == null || code.isEmpty() ? "" : "EAN " + code + " · ")
                    + "ostatnio " + deliveries.getFirst().line.price.setScale(2, RoundingMode.HALF_UP)
                            .toPlainString().replace('.', ',')
                    + " zł";
            return new PurchasePriceComparison.LinkCandidate(itm8, name, brand, nomenclature, hint);
        }
    }

    /** Wiersz raportu przed filtrami. */
    private static final class RowData {
        final Map<UUID, Article> articles = new LinkedHashMap<>();
        final Map<UUID, UUID> linkIds = new HashMap<>();
        final Map<UUID, String> memberItm8 = new HashMap<>();
        /** Stały klucz wiersza: najmniejszy „sklep|ITM8” jego artykułów. */
        String key;
        boolean linked;
        String ean;
        String name;
        String brand;
        String nomenclature;
        boolean weighted;
        boolean packSuspect;
        /** Kody sklepów dały sprzeczne przeliczniki opakowania: ceny innych sklepów mogą być źle przeliczone. */
        boolean unitConflict;
        boolean cadencier;
        BigDecimal spread;
        /**
         * Różnica cen wynika tylko z ceny bazy w okresie: najniższa cena każdego sklepu jest z przyjęcia od bazy (538,
         * 88110), więc sklepy kupiły u tego samego dostawcy, tylko w innych dniach (promocja, zmiana cennika).
         */
        boolean baseDifference;
        String haystack;

        void finish(List<UUID> storeIds) {
            key = articles.values().stream().map(article -> article.storeId + "|" + article.itm8)
                    .min(Comparator.naturalOrder()).orElseThrow();
            Article first = storeIds.stream().map(articles::get).filter(Objects::nonNull).findFirst().orElseThrow();
            // Jednostka porównania: sztuka artykułu pierwszego sklepu.
            BigDecimal reference = first.weight;
            articles.values().forEach(article -> article.finish(reference));
            String pair = PairEan.of(first.ean);
            ean = pair != null ? pair
                    : first.ean == null ? null : first.ean.strip().replaceFirst("^0+(?=\\d)", "");
            name = first.name;
            brand = first.brand;
            nomenclature = first.nomenclature;
            weighted = articles.values().stream().allMatch(article -> article.eans.isEmpty())
                    || articles.values().stream().anyMatch(article -> article.nomenclature != null
                            && article.nomenclature.length() >= 2
                            && WEIGHTED_REGIONS.contains(article.nomenclature.substring(0, 2)));
            cadencier = articles.values().stream().anyMatch(article -> article.cadencierPrice != null);
            List<BigDecimal> lowest = articles.values().stream().map(article -> article.lowest)
                    .filter(Objects::nonNull).toList();
            packSuspect = unitConflict || packSuspect(lowest);
            if (lowest.size() >= 2 && !packSuspect) {
                BigDecimal min = lowest.stream().min(Comparator.naturalOrder()).orElseThrow();
                BigDecimal max = lowest.stream().max(Comparator.naturalOrder()).orElseThrow();
                spread = min.signum() > 0
                        ? max.subtract(min).multiply(HUNDRED).divide(min, 1, RoundingMode.HALF_UP)
                        : null;
            }
            baseDifference = spread != null && spread.signum() > 0 && articles.values().stream()
                    .filter(article -> article.lowest != null).allMatch(article -> article.lowestFromBase);
            StringBuilder text = new StringBuilder();
            text.append(' ').append(Objects.requireNonNullElse(ean, ""));
            for (Article article : articles.values()) {
                text.append(' ').append(article.itm8.replaceFirst("^0+(?=\\d)", ""));
                text.append(' ').append(Objects.requireNonNullElse(article.name, ""));
                text.append(' ').append(Objects.requireNonNullElse(article.brand, ""));
                if (article.ean != null) {
                    text.append(' ').append(article.ean.strip().replaceFirst("^0+(?=\\d)", ""));
                }
                article.eans.forEach(code -> text.append(' ').append(code));
                article.deliveries.stream().map(delivered -> delivered.line.supplierName).filter(Objects::nonNull)
                        .distinct().forEach(supplier -> text.append(' ').append(supplier));
            }
            haystack = " " + ReportText.normalize(text.toString()) + " ";
        }

        /** Każde słowo jako początek słowa (nazwa, marka, dostawca) albo fragment kodu (EAN, ITM8). */
        boolean matches(List<String> words) {
            for (String word : words) {
                boolean digits = word.chars().allMatch(Character::isDigit);
                if (!(digits ? haystack.contains(word) : haystack.contains(" " + word))) {
                    return false;
                }
            }
            return true;
        }

        boolean inNomenclature(List<String> codes) {
            if (codes.isEmpty()) {
                return true;
            }
            return articles.values().stream().anyMatch(article -> article.nomenclature != null
                    && codes.stream().anyMatch(article.nomenclature::startsWith));
        }

        boolean inCadencier(Cadencier filter) {
            return switch (filter) {
                case ALL -> true;
                case IN -> cadencier;
                case OUT -> !cadencier;
            };
        }

        boolean inView(View view, int storeCount, UUID onlyStore) {
            return switch (view) {
                case ONLY -> articles.size() == 1 && (onlyStore == null || articles.containsKey(onlyStore));
                case ALL -> true;
                case COMPARED -> articles.size() >= 2;
                case DIFFERENT -> spread != null && spread.signum() > 0;
                case PACK -> packSuspect;
                case TO_LINK -> weighted && !linked && storeCount > 1 && articles.size() < storeCount;
            };
        }

        /** ITM8 artykułu z kartoteki sklepu w wierszu, też połączonego bez zakupu; towar spoza kartoteki nie ma ceny. */
        String catalogItm8(UUID storeId) {
            Article article = articles.get(storeId);
            if (article == null) {
                return memberItm8.get(storeId);
            }
            return article.incarnation == null ? article.itm8 : null;
        }

        PurchasePriceComparison.Row toDto(List<UUID> storeIds, Map<UUID, LinkedKsefInvoice> invoices,
                Map<UUID, Map<String, Shelf>> shelves) {
            List<PurchasePriceComparison.Cell> cells = storeIds.stream().map(storeId -> {
                Article article = articles.get(storeId);
                String catalog = catalogItm8(storeId);
                Shelf shelf = catalog == null ? null : shelves.getOrDefault(storeId, Map.of()).get(catalog);
                BigDecimal salePrice = shelf == null ? null : shelf.price();
                PurchasePriceComparison.Promo promo = shelf == null ? null : shelf.promo();
                if (article != null) {
                    return new PurchasePriceComparison.Cell(storeId, article.itm8, article.name,
                            article.brand, linkIds.get(storeId), article.factor(), article.cadencierPrice,
                            salePrice, promo, article.prices(invoices), article.formerCode);
                }
                return new PurchasePriceComparison.Cell(storeId, memberItm8.get(storeId), null, null,
                        linkIds.get(storeId), null, null, salePrice, promo, List.of(), false);
            }).toList();
            return new PurchasePriceComparison.Row(key, ean, name, brand, nomenclature, weighted, linked, packSuspect,
                    cadencier, spread, cells);
        }
    }
}
