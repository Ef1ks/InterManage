package com.intermanage.backend.pricecheck.service;

import java.math.BigDecimal;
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

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.PairEan;
import com.intermanage.backend.common.component.ReportText;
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
import com.intermanage.backend.pricecheck.dto.PurchasePriceComparison;
import com.intermanage.backend.product.dto.ArticleLinks;
import com.intermanage.backend.product.service.ArticleStoreLinkService;
import com.intermanage.backend.store.dto.StoreSummary;
import com.intermanage.backend.store.service.StoreService;

/**
 * Porównanie cen zakupu w sklepach użytkownika: ceny netto z przyjęć PZ okresu (z bonu, bez korekt), w każdym sklepie
 * wszystkie różne ceny od najniższej. Towar łączy się między sklepami po EAN-ie z kartoteki, a towar wagowy (rejony
 * {@link #WEIGHTED_REGIONS}) i bez wspólnego EAN-u przez połączenia artykułów sklepów (jak raport lady).
 * <p>
 * Przyjęcia każdego sklepu czekają w pamięci {@value #CACHE_MINUTES} min (kolejne strony i filtry bez zapytań), a
 * łączenie artykułów liczy się przy każdym żądaniu, więc nowe połączenie działa od razu.
 */
@Service
public class PurchasePriceComparisonService {

    public static final int MAX_DAYS = 366;
    public static final int MAX_LIMIT = 200;
    /** Rejony towaru wagowego: kody wagi są w każdym sklepie inne, więc towar łączy się ręcznie. */
    public static final Set<String> WEIGHTED_REGIONS = Set.of("32", "33", "34", "35");
    private static final int CACHE_MINUTES = 5;
    private static final int CACHE_SIZE = 64;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal ONE_ZLOTY = BigDecimal.ONE;

    /** Które wiersze pokazać. */
    public enum View {
        /** Wszystkie kupione towary. */
        ALL,
        /** Kupione w co najmniej dwóch sklepach. */
        COMPARED,
        /** Kupione w co najmniej dwóch sklepach w różnych najniższych cenach. */
        DIFFERENT,
        /** Wagowe bez połączenia, których brakuje w części sklepów. */
        TO_LINK
    }

    public enum Sort {
        NAME, EAN, SPREAD
    }

    public record Request(LocalDate from, LocalDate to, List<UUID> stores, String query, List<String> nomenclatures,
            View view, Sort sort, int offset, int limit) {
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
    private final TransactionTemplate readOnly;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    /** Wczytywanie w toku: kolejne żądania z tym samym sklepem i okresem czekają na nie. */
    private final Map<String, CompletableFuture<List<Line>>> loading = new ConcurrentHashMap<>();

    public PurchasePriceComparisonService(DocumentLineRepository lines, DocumentRepository documents,
            DocumentKsefLinkService invoiceLinks, DocumentService documentService, KsefInvoiceService ksefInvoices,
            KsefSupplierAccessService supplierAccess, ArticleStoreLinkService articleLinks, StoreService storeService,
            AppUserRepository users, PlatformTransactionManager transactions) {
        this.lines = lines;
        this.documents = documents;
        this.invoiceLinks = invoiceLinks;
        this.documentService = documentService;
        this.ksefInvoices = ksefInvoices;
        this.supplierAccess = supplierAccess;
        this.articleLinks = articleLinks;
        this.storeService = storeService;
        this.users = users;
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
    }

    /** Bez transakcji na całe żądanie: sklepy wczytują się równolegle, każdy we własnej transakcji. */
    public PurchasePriceComparison report(UUID storeId, UUID userId, Request request) {
        checkPeriod(request.from(), request.to());
        List<StoreSummary> stores = stores(storeId, userId, request.stores());
        List<UUID> ids = stores.stream().map(StoreSummary::id).toList();
        List<RowData> rows = rows(ids, request.from(), request.to());

        List<String> words = words(request.query());
        List<String> codes = request.nomenclatures() == null ? List.of()
                : request.nomenclatures().stream().map(code -> code.replaceAll("\\D", "")).filter(c -> !c.isEmpty())
                        .toList();
        View view = request.view() == null ? View.ALL : request.view();
        List<RowData> filtered = rows.stream()
                .filter(row -> row.matches(words) && row.inNomenclature(codes) && row.inView(view, ids.size()))
                .sorted(comparator(request.sort()))
                .toList();

        int limit = Math.clamp(request.limit(), 1, MAX_LIMIT);
        int offset = Math.clamp(request.offset(), 0, filtered.size());
        List<RowData> page = filtered.subList(offset, Math.min(filtered.size(), offset + limit));
        Map<UUID, LinkedKsefInvoice> invoices = invoices(page);
        return new PurchasePriceComparison(request.from(), request.to(),
                stores.stream().map(store -> new PurchasePriceComparison.Store(store.id(), store.number(),
                        store.name())).toList(),
                filtered.size(), offset, offset + page.size() < filtered.size(),
                page.stream().map(row -> row.toDto(ids, invoices)).toList());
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
        List<RowData> rows = rows(ids, from, to);
        RowData source = rows.stream()
                .filter(row -> row.articles.containsKey(sourceStoreId)
                        && row.articles.get(sourceStoreId).itm8.equals(code))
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
            throw ApiException.badRequest("Okres może mieć najwyżej " + MAX_DAYS + " dni");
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

    private List<RowData> rows(List<UUID> storeIds, LocalDate from, LocalDate to) {
        Map<UUID, List<Line>> raw = load(storeIds, from, to);
        ArticleLinks links = articleLinks.between(storeIds);
        Map<String, RowData> rows = new LinkedHashMap<>();
        for (UUID storeId : storeIds) {
            for (Line line : raw.get(storeId)) {
                String key = key(links, storeId, line.itm8, line.ean);
                RowData row = rows.computeIfAbsent(key, RowData::new);
                row.linked |= key.startsWith("L");
                row.articles.computeIfAbsent(storeId, id -> new Article(line)).deliveries.add(line);
            }
        }
        for (RowData row : rows.values()) {
            if (row.linked) {
                String groupKey = row.key.substring(1);
                for (UUID storeId : storeIds) {
                    String member = links.member(groupKey, storeId);
                    if (member != null) {
                        row.linkIds.put(storeId, links.linkId(storeId, member));
                        row.memberItm8.put(storeId, member);
                    }
                }
            }
            row.finish(storeIds);
        }
        return new ArrayList<>(rows.values());
    }

    /**
     * Wiersz towaru: połączone artykuły sklepów razem, inaczej EAN z kartoteki, a bez wspólnego EAN-u ITM8 (lokalny
     * ITM8 {@code 99…} jest w każdym sklepie innym towarem, więc tylko w swoim sklepie).
     */
    static String key(ArticleLinks links, UUID storeId, String itm8, String ean) {
        if (links.linkId(storeId, itm8) != null) {
            return "L" + links.key(storeId, itm8);
        }
        String code = PairEan.of(ean);
        if (code != null) {
            return "E" + code;
        }
        String shortItm8 = itm8.replaceFirst("^0+", "");
        return shortItm8.startsWith("99") ? "S" + storeId + "|" + itm8 : "I" + itm8;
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
            row.articles.forEach((storeId, article) -> article.deliveries
                    .forEach(line -> byStore.computeIfAbsent(storeId, id -> new HashSet<>()).add(line.documentId)));
        }
        if (byStore.isEmpty()) {
            return Map.of();
        }
        Map<UUID, LinkedKsefInvoice> result = new HashMap<>();
        readOnly.executeWithoutResult(status -> byStore.forEach((storeId, ids) -> {
            List<Document> found = documents.findAllById(ids);
            invoiceLinks.invoicesOf(storeId, found).forEach((documentId, linked) -> {
                LinkedKsefInvoice invoice = invoiceOf(linked);
                if (invoice != null) {
                    result.put(documentId, invoice);
                }
            });
        }));
        return result;
    }

    private Map<UUID, List<Line>> load(List<UUID> storeIds, LocalDate from, LocalDate to) {
        Map<UUID, List<Line>> result = new HashMap<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Map<UUID, Future<List<Line>>> futures = new LinkedHashMap<>();
            for (UUID storeId : storeIds) {
                futures.put(storeId, pool.submit(() -> raw(storeId, from, to)));
            }
            for (Map.Entry<UUID, Future<List<Line>>> entry : futures.entrySet()) {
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

    /** Przyjęcia sklepu z okresu, z pamięci albo z bazy; to samo wczytywanie w toku jest wspólne. */
    private List<Line> raw(UUID storeId, LocalDate from, LocalDate to) {
        String key = storeId + "|" + from + "|" + to;
        Instant now = Instant.now();
        Cached cached = cache.get(key);
        if (cached != null && cached.at.plus(Duration.ofMinutes(CACHE_MINUTES)).isAfter(now)) {
            return cached.lines;
        }
        CompletableFuture<List<Line>> mine = new CompletableFuture<>();
        CompletableFuture<List<Line>> running = loading.putIfAbsent(key, mine);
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
            List<Line> loaded = readOnly.execute(status -> lines
                    .findDeliveryPrices(storeId, from.atStartOfDay(), to.plusDays(1).atStartOfDay()).stream()
                    .map(Line::of).toList());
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

    private record Cached(List<Line> lines, Instant at) {
    }

    /** Artykuł w przyjęciu PZ. */
    private record Line(String itm8, UUID documentId, String number, LocalDate date, String supplierCode,
            String supplierName, BigDecimal quantity, BigDecimal price, String ean, String name,
            String nomenclature) {

        static Line of(DocumentLineRepository.DeliveryPrice row) {
            return new Line(row.getItm8(), row.getDocumentId(), row.getDocumentNumber(),
                    row.getDocumentDate().toLocalDate(), row.getSupplierCode(), row.getSupplierName(),
                    row.getQuantity(), row.getPrice(), row.getEan(), row.getName(), row.getNomenclature());
        }
    }

    /** Artykuł sklepu w wierszu z jego przyjęciami. */
    private static final class Article {
        final String itm8;
        final String name;
        final String ean;
        final String nomenclature;
        final List<Line> deliveries = new ArrayList<>();
        BigDecimal lowest;

        Article(Line line) {
            this.itm8 = line.itm8;
            this.name = line.name;
            this.ean = line.ean;
            this.nomenclature = line.nomenclature;
        }

        /** Ceny od najniższej (bez faktur, do porównań i filtrów). */
        void finish() {
            Map<BigDecimal, List<Line>> grouped = new TreeMap<>();
            for (Line line : deliveries) {
                grouped.computeIfAbsent(priceGroup(line.price), price -> new ArrayList<>()).add(line);
            }
            deliveries.sort(Comparator.comparing((Line line) -> line.date).reversed()
                    .thenComparing(line -> line.number, Comparator.reverseOrder()));
            lowest = grouped.isEmpty() ? null : grouped.keySet().iterator().next();
        }

        List<PurchasePriceComparison.Price> prices(Map<UUID, LinkedKsefInvoice> invoices) {
            Map<BigDecimal, List<PurchasePriceComparison.Delivery>> grouped = new TreeMap<>();
            for (Line line : deliveries) {
                LinkedKsefInvoice invoice = invoices.get(line.documentId);
                grouped.computeIfAbsent(priceGroup(line.price), price -> new ArrayList<>())
                        .add(new PurchasePriceComparison.Delivery(line.documentId, line.number, line.date,
                                line.supplierCode, line.supplierName, line.quantity, line.price,
                                invoice == null ? null : invoice.id(),
                                invoice == null ? null : invoice.invoiceNumber()));
            }
            return grouped.entrySet().stream()
                    .map(entry -> new PurchasePriceComparison.Price(entry.getKey(), entry.getValue()))
                    .toList();
        }

        PurchasePriceComparison.LinkCandidate candidate() {
            String code = ean == null ? null : ean.strip().replaceFirst("^0+(?=\\d)", "");
            String hint = (code == null || code.isEmpty() ? "" : "EAN " + code + " · ")
                    + "ostatnio " + deliveries.getFirst().price.setScale(2, RoundingMode.HALF_UP)
                            .toPlainString().replace('.', ',')
                    + " zł";
            return new PurchasePriceComparison.LinkCandidate(itm8, name, hint);
        }
    }

    /** Wiersz raportu przed filtrami. */
    private static final class RowData {
        final String key;
        final Map<UUID, Article> articles = new LinkedHashMap<>();
        final Map<UUID, UUID> linkIds = new HashMap<>();
        final Map<UUID, String> memberItm8 = new HashMap<>();
        boolean linked;
        String ean;
        String name;
        String nomenclature;
        boolean weighted;
        BigDecimal spread;
        String haystack;

        RowData(String key) {
            this.key = key;
        }

        void finish(List<UUID> storeIds) {
            articles.values().forEach(Article::finish);
            Article first = storeIds.stream().map(articles::get).filter(Objects::nonNull).findFirst().orElseThrow();
            String pair = PairEan.of(first.ean);
            ean = pair != null ? pair
                    : first.ean == null ? null : first.ean.strip().replaceFirst("^0+(?=\\d)", "");
            name = first.name;
            nomenclature = first.nomenclature;
            weighted = !key.startsWith("E") || articles.values().stream().anyMatch(article -> article.nomenclature != null
                    && article.nomenclature.length() >= 2
                    && WEIGHTED_REGIONS.contains(article.nomenclature.substring(0, 2)));
            List<BigDecimal> lowest = articles.values().stream().map(article -> article.lowest)
                    .filter(Objects::nonNull).toList();
            if (lowest.size() >= 2) {
                BigDecimal min = lowest.stream().min(Comparator.naturalOrder()).orElseThrow();
                BigDecimal max = lowest.stream().max(Comparator.naturalOrder()).orElseThrow();
                spread = min.signum() > 0
                        ? max.subtract(min).multiply(HUNDRED).divide(min, 1, RoundingMode.HALF_UP)
                        : null;
            }
            StringBuilder text = new StringBuilder();
            text.append(' ').append(Objects.requireNonNullElse(ean, ""));
            for (Article article : articles.values()) {
                text.append(' ').append(article.itm8.replaceFirst("^0+(?=\\d)", ""));
                text.append(' ').append(Objects.requireNonNullElse(article.name, ""));
                if (article.ean != null) {
                    text.append(' ').append(article.ean.strip().replaceFirst("^0+(?=\\d)", ""));
                }
                article.deliveries.stream().map(line -> line.supplierName).filter(Objects::nonNull).distinct()
                        .forEach(supplier -> text.append(' ').append(supplier));
            }
            haystack = " " + ReportText.normalize(text.toString()) + " ";
        }

        /** Każde słowo jako początek słowa (nazwa, dostawca) albo fragment kodu (EAN, ITM8). */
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

        boolean inView(View view, int storeCount) {
            return switch (view) {
                case ALL -> true;
                case COMPARED -> articles.size() >= 2;
                case DIFFERENT -> spread != null && spread.signum() > 0;
                case TO_LINK -> weighted && !linked && storeCount > 1 && articles.size() < storeCount;
            };
        }

        PurchasePriceComparison.Row toDto(List<UUID> storeIds, Map<UUID, LinkedKsefInvoice> invoices) {
            List<PurchasePriceComparison.Cell> cells = storeIds.stream().map(storeId -> {
                Article article = articles.get(storeId);
                if (article != null) {
                    return new PurchasePriceComparison.Cell(storeId, article.itm8, article.name,
                            linkIds.get(storeId), article.prices(invoices));
                }
                return new PurchasePriceComparison.Cell(storeId, memberItm8.get(storeId), null,
                        linkIds.get(storeId), List.of());
            }).toList();
            return new PurchasePriceComparison.Row(key, ean, name, nomenclature, weighted, linked, spread, cells);
        }
    }
}
