package com.intermanage.backend.sales.service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import java.util.function.Supplier;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.common.component.Percent;
import com.intermanage.backend.common.component.ReportPeriod;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.repository.DocumentLineRepository;
import com.intermanage.backend.document.repository.DocumentLineRepository.ArticleLoss;
import com.intermanage.backend.nomenclature.entity.Nomenclature;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.product.dto.ArticleLinks;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.product.service.ArticleStoreLinkService;
import com.intermanage.backend.promotion.service.PromotionReportService;
import com.intermanage.backend.sales.component.RegionGroups;
import com.intermanage.backend.sales.dto.CounterReport;
import com.intermanage.backend.sales.dto.MarginGapReport;
import com.intermanage.backend.sales.dto.MarginGapReport.Article;
import com.intermanage.backend.sales.dto.MarginGapReport.Basis;
import com.intermanage.backend.sales.dto.MarginGapReport.Decomposition;
import com.intermanage.backend.sales.dto.MarginGapReport.Group;
import com.intermanage.backend.sales.dto.MarginGapReport.Purchase;
import com.intermanage.backend.sales.dto.MarginGapReport.Reason;
import com.intermanage.backend.sales.dto.MarginGapReport.Side;
import com.intermanage.backend.sales.dto.MarginGapReport.Thresholds;
import com.intermanage.backend.sales.dto.MarginGapReport.Worse;
import com.intermanage.backend.sales.repository.SaleRepository;
import com.intermanage.backend.sales.repository.SaleRepository.ArticlePromotionSales;
import com.intermanage.backend.sales.repository.SaleRepository.ArticleSales;

/**
 * Gdzie sklep ma gorszą marżę niż sklep porównywany i dlaczego. Ten sam okres w obu sklepach; artykuły łączą się po
 * ITM8 i po połączeniach artykułów sklepów (raport lady), bo lokalne kody {@code 99…} są w każdym sklepie inne.
 * <p>
 * Artykuł z marżą % niższą o co najmniej próg (przy minimalnej ilości i sprzedaży) jest „z gorszą marżą”, a powody
 * liczą się z cen i kosztów za sztukę, udziału sprzedaży w promocji i likwidacji. Różnica marży % grupy rozkłada się
 * dokładnie na: gorsze marże na tych samych artykułach, inny udział artykułów, artykuły tylko u nas i tylko u nich.
 * <p>
 * Dane artykułów obu sklepów (kilka zapytań na cały sklep, z promocjami ok. 1-3 s) czekają w pamięci
 * {@value #CACHE_MINUTES} min, więc kolejne rozwinięcia i zmiany progów liczą się od razu.
 */
@Service
public class MarginGapService {

    static final BigDecimal DEFAULT_MIN_GAP = BigDecimal.valueOf(3);
    static final BigDecimal DEFAULT_MIN_QUANTITY = BigDecimal.TEN;
    static final BigDecimal DEFAULT_MIN_SALE = BigDecimal.valueOf(100);
    /** Powód „cena”: nasza cena brutto za sztukę niższa o co najmniej tyle %. */
    static final BigDecimal PRICE_REASON_PERCENT = BigDecimal.valueOf(2);
    /** Powód „zakup”: nasz koszt FIFO za sztukę wyższy o co najmniej tyle %. */
    static final BigDecimal COST_REASON_PERCENT = BigDecimal.valueOf(2);
    /** Powód „promocja”: udział sztuk sprzedanych w promocji wyższy o co najmniej tyle p.p. */
    static final BigDecimal PROMOTION_REASON_POINTS = BigDecimal.TEN;
    /** Powód „straty”: likwidacje (% sprzedaży brutto) wyższe o co najmniej tyle p.p. */
    static final BigDecimal LOSS_REASON_POINTS = BigDecimal.ONE;
    static final int CACHE_MINUTES = 5;
    private static final int CACHE_SIZE = 30;
    /** Koszt FIFO za sztukę różny od ostatniego zakupu o więcej niż ten ułamek = koszt do sprawdzenia. */
    static final BigDecimal FIFO_TOLERANCE = new BigDecimal("0.5");
    /** Skąd ostatnia cena zakupu: przyjęcia z tylu dni. */
    static final int PURCHASE_DAYS = 365;
    /** Najwięcej artykułów w jednym poziomie, dla których czytamy stan dziś (cena na półce). */
    private static final int NOW_LIMIT = 600;

    private static final Pattern PARENT = Pattern.compile("([0-9]{2}){0,3}");
    private static final Pattern FILTER_CODE = Pattern.compile("([0-9]{2}){1,3}");
    private static final MathContext MC = MathContext.DECIMAL64;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final SaleRepository sales;
    private final DocumentLineRepository documentLines;
    private final NomenclatureRepository nomenclatures;
    private final ProductRepository products;
    private final ArticleStoreLinkService articleLinks;
    private final CounterReportService counterReports;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    /** Liczenie sum w toku: kolejne żądania z tymi samymi ustawieniami czekają na nie. */
    private final Map<String, CompletableFuture<Raw>> loading = new ConcurrentHashMap<>();
    private final TransactionTemplate readOnly;

    public MarginGapService(SaleRepository sales, DocumentLineRepository documentLines,
            NomenclatureRepository nomenclatures, ProductRepository products, ArticleStoreLinkService articleLinks,
            CounterReportService counterReports, PlatformTransactionManager transactions) {
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
        this.sales = sales;
        this.documentLines = documentLines;
        this.nomenclatures = nomenclatures;
        this.products = products;
        this.articleLinks = articleLinks;
        this.counterReports = counterReports;
    }

    /** Parametry raportu; {@code null} w progach = wartości domyślne. */
    public record Request(LocalDate from, LocalDate to, UUID otherStoreId, String parent, boolean unassigned,
            Basis basis, boolean worseOnly, BigDecimal minGap, BigDecimal minQuantity, BigDecimal minSale,
            Reason reason, List<String> nomenclatures) {
    }

    /**
     * Bez transakcji na całe żądanie: sumy obu sklepów liczą się kilka sekund w osobnych transakcjach, a żądanie nie
     * trzyma w tym czasie połączenia z bazą (kilka żądań naraz wyczerpywało pulę).
     */
    public MarginGapReport report(UUID storeId, UUID userId, Request request) {
        ReportPeriod.check(request.from(), request.to());
        if (request.otherStoreId() == null || request.otherStoreId().equals(storeId)) {
            throw ApiException.badRequest("Wybierz sklep do porównania");
        }
        CounterReport.Option other = readOnly.execute(status -> counterReports.options(storeId, userId)).stream()
                .filter(option -> option.id().equals(request.otherStoreId())).findFirst()
                .orElseThrow(() -> ApiException.forbidden("Porównać można tylko swoje sklepy i sklepy zaprzyjaźnione"));
        Raw raw = raw(storeId, request.otherStoreId(), request.from(), request.to());
        return readOnly.execute(status -> build(storeId, request, other, raw));
    }

    private MarginGapReport build(UUID storeId, Request request, CounterReport.Option other, Raw raw) {
        String parent = request.parent() == null ? "" : request.parent().strip();
        if (!PARENT.matcher(parent).matches()) {
            throw ApiException.badRequest("Nieprawidłowa pozycja nomenklatury");
        }
        List<String> filter = request.nomenclatures() == null ? List.of()
                : request.nomenclatures().stream().map(String::strip).filter(code -> !code.isEmpty()).toList();
        if (filter.stream().anyMatch(code -> !FILTER_CODE.matcher(code).matches())) {
            throw ApiException.badRequest("Nieprawidłowy kod nomenklatury w filtrze");
        }
        Basis basis = request.basis() == null ? Basis.SALES : request.basis();
        Thresholds thresholds = new Thresholds(positive(request.minGap(), DEFAULT_MIN_GAP),
                positive(request.minQuantity(), DEFAULT_MIN_QUANTITY), positive(request.minSale(), DEFAULT_MIN_SALE));

        Data data = pair(storeId, request.otherStoreId(), raw,
                articleLinks.between(List.of(storeId, request.otherStoreId())));
        BigDecimal ourStoreGross = BigDecimal.ZERO;
        BigDecimal theirStoreGross = BigDecimal.ZERO;
        for (Item item : data.items.values()) {
            ourStoreGross = ourStoreGross.add(item.ours.gross);
            theirStoreGross = theirStoreGross.add(item.theirs.gross);
        }
        Rules rules = new Rules(basis, thresholds, request.reason(), ourStoreGross, theirStoreGross);
        List<Item> all = data.items.values().stream()
                .filter(item -> filter.isEmpty() || filter.stream().anyMatch(item.subfamily::startsWith))
                .toList();
        Group total = group("", null, all, rules);

        boolean articleLevel = request.unassigned() || parent.length() == 6;
        List<Item> scope = all.stream().filter(item -> request.unassigned() ? item.subfamily.isEmpty()
                : item.subfamily.startsWith(parent)).toList();
        if (request.worseOnly()) {
            scope = scope.stream().filter(rules::worse).toList();
        }
        List<Group> groups = List.of();
        List<Article> articles = List.of();
        if (articleLevel) {
            // Artykuł sprzedany tylko w dniach gazetki nie ma już czego porównać.
            List<Item> shown = scope.stream().filter(item -> !item.empty()).sorted(articleOrder(rules)).toList();
            Map<String, Now> now = now(storeId, request.otherStoreId(), shown.stream().limit(NOW_LIMIT).toList());
            articles = shown.stream().map(item -> article(item, rules, now.get(item.key))).toList();
        } else {
            int length = parent.length() + 2;
            Map<String, List<Item>> byCode = new TreeMap<>();
            for (Item item : scope) {
                if (item.subfamily.isEmpty()) {
                    if (parent.isEmpty()) {
                        byCode.computeIfAbsent("", key -> new ArrayList<>()).add(item);
                    }
                    continue;
                }
                byCode.computeIfAbsent(code(item.subfamily, length), key -> new ArrayList<>()).add(item);
            }
            groups = byCode.entrySet().stream()
                    .map(entry -> group(entry.getKey(), data.names.get(entry.getKey()), entry.getValue(), rules))
                    .sorted(Comparator.comparing((Group group) -> group.worse().lostMargin()).reversed()
                            .thenComparing(group -> group.code().isEmpty())
                            .thenComparing(Group::code))
                    .toList();
        }
        return new MarginGapReport(request.from(), request.to(),
                new MarginGapReport.OtherStore(other.id(), other.number(), other.name()), basis, thresholds,
                request.unassigned() ? null : parent, articleLevel, total, groups, articles, data.ourLastSaleDate,
                data.theirLastSaleDate);
    }

    private static BigDecimal positive(BigDecimal value, BigDecimal fallback) {
        return value == null || value.signum() < 0 ? fallback : value;
    }

    private static String code(String subfamily, int length) {
        return subfamily.length() > length ? subfamily.substring(0, length) : subfamily;
    }

    // ---------------------------------------------------------------- dane

    /**
     * Sumy obu sklepów czekają w pamięci, a artykuły łączą się przy każdym żądaniu: nowe połączenie artykułów sklepów
     * działa od razu. Te same sumy liczą się raz: żądanie w trakcie liczenia (przeglądarka ponawia je po każdej
     * zmianie w aplikacji) czeka na to samo liczenie zamiast zaczynać od nowa.
     */
    private Raw raw(UUID storeId, UUID otherId, LocalDate from, LocalDate to) {
        String key = storeId + "|" + otherId + "|" + from + "|" + to;
        Instant now = Instant.now();
        Cached cached = cache.get(key);
        if (cached != null && cached.at.plus(Duration.ofMinutes(CACHE_MINUTES)).isAfter(now)) {
            return cached.raw;
        }
        CompletableFuture<Raw> mine = new CompletableFuture<>();
        CompletableFuture<Raw> running = loading.putIfAbsent(key, mine);
        if (running != null) {
            return join(running);
        }
        try {
            Raw raw = load(storeId, otherId, from, to);
            if (cache.size() >= CACHE_SIZE) {
                cache.entrySet().removeIf(entry -> entry.getValue().at.plus(Duration.ofMinutes(CACHE_MINUTES))
                        .isBefore(now));
                if (cache.size() >= CACHE_SIZE) {
                    cache.clear();
                }
            }
            cache.put(key, new Cached(raw, Instant.now()));
            mine.complete(raw);
            return raw;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            loading.remove(key, mine);
        }
    }

    private static Raw join(CompletableFuture<Raw> running) {
        try {
            return running.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw e;
        }
    }

    /**
     * Zapytania obu sklepów idą równolegle, każde we własnej transakcji tylko do odczytu (ustawienia raportu są
     * lokalne dla transakcji): jedno po drugim to ok. 8 s na produkcji, równolegle tyle, co najwolniejsze (ok. 2 s).
     */
    private Raw load(UUID storeId, UUID otherId, LocalDate from, LocalDate to) {
        LocalDateTime since = to.minusDays(PURCHASE_DAYS).atStartOfDay();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<List<Sold>> ourSales = pool.submit(() -> read(false,
                    () -> sold(sales.sumArticles(storeId, from, to))));
            Future<List<Sold>> theirSales = pool.submit(() -> read(false,
                    () -> sold(sales.sumArticles(otherId, from, to))));
            Future<List<Lost>> ourLosses = pool.submit(() -> read(false,
                    () -> counted(documentLines.sumArticleLosses(storeId, "", from, to))));
            Future<List<Lost>> theirLosses = pool.submit(() -> read(false,
                    () -> counted(documentLines.sumArticleLosses(otherId, "", from, to))));
            Future<List<Promo>> ourPromo = pool.submit(() -> read(true,
                    () -> promo(sales.sumArticlePromotionSales(storeId, from, to,
                            PromotionReportService.PRICE_FACTOR, PromotionReportService.MIN_REFERENCE_DAYS))));
            Future<List<Promo>> theirPromo = pool.submit(() -> read(true,
                    () -> promo(sales.sumArticlePromotionSales(otherId, from, to,
                            PromotionReportService.PRICE_FACTOR, PromotionReportService.MIN_REFERENCE_DAYS))));
            Future<List<Sold>> ourLeaflet = pool.submit(() -> read(true,
                    () -> leafletDays(sales.sumLeafletDaySales(storeId, from, to))));
            Future<List<Sold>> theirLeaflet = pool.submit(() -> read(true,
                    () -> leafletDays(sales.sumLeafletDaySales(otherId, from, to))));
            Future<Map<String, Purchase>> ourPurchases = pool.submit(() -> read(false,
                    () -> purchases(documentLines.findLastDeliveryPrices(storeId, since))));
            Future<Map<String, Purchase>> theirPurchases = pool.submit(() -> read(false,
                    () -> purchases(documentLines.findLastDeliveryPrices(otherId, since))));
            Map<String, String> names = readOnly.execute(status -> {
                Map<String, String> result = new HashMap<>();
                for (UUID id : List.of(storeId, otherId)) {
                    for (Nomenclature nomenclature : nomenclatures.findAllByStore(id)) {
                        result.putIfAbsent(nomenclature.getCode(),
                                nomenclature.getName().replaceFirst("^\\d+_", "").strip());
                    }
                }
                return result;
            });
            LocalDate ourLast = readOnly.execute(status -> sales.findCoverage(storeId).getLastDate());
            LocalDate theirLast = readOnly.execute(status -> sales.findCoverage(otherId).getLastDate());
            return new Raw(get(ourSales), get(theirSales), get(ourLosses), get(theirLosses), get(ourPromo),
                    get(theirPromo), get(ourPurchases), get(theirPurchases), get(ourLeaflet), get(theirLeaflet),
                    Map.copyOf(names), ourLast, theirLast);
        }
    }

    /** Zapytanie raportu we własnej transakcji tylko do odczytu; wynik przepisany na rekordy jeszcze w niej. */
    private <T> T read(boolean avoidMergeJoin, Supplier<T> query) {
        return readOnly.execute(status -> {
            sales.tuneForReport();
            if (avoidMergeJoin) {
                sales.avoidMergeJoin();
            }
            return query.get();
        });
    }

    private static <T> T get(Future<T> future) {
        try {
            return future.get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, Purchase> purchases(List<DocumentLineRepository.LastDeliveryPrice> rows) {
        Map<String, Purchase> result = new HashMap<>();
        for (DocumentLineRepository.LastDeliveryPrice row : rows) {
            result.put(row.getItm8(), new Purchase(row.getPrice(),
                    row.getDocumentDate() == null ? null : row.getDocumentDate().toLocalDate(), row.getSupplierCode(),
                    row.getSupplierName()));
        }
        return result;
    }

    private static List<Sold> sold(List<ArticleSales> rows) {
        return rows.stream().map(row -> new Sold(row.getItm8(), row.getSubfamilyCode(), row.getName(), row.getEan(),
                row.getBrand(), row.getQuantity(), row.getCostValue(), row.getSaleValueGross(), row.getSaleValueNet(),
                row.getMarginValue())).toList();
    }

    private static List<Sold> leafletDays(List<SaleRepository.LeafletDaySales> rows) {
        return rows.stream().map(row -> new Sold(row.getItm8(), null, null, null, null, row.getQuantity(),
                row.getCostValue(), row.getSaleValueGross(), row.getSaleValueNet(), row.getMarginValue())).toList();
    }

    private static List<Promo> promo(List<ArticlePromotionSales> rows) {
        return rows.stream().map(row -> new Promo(row.getItm8(), row.getQuantity())).toList();
    }

    /**
     * Wiersz artykułu: połączone artykuły sklepów (raport lady) razem, inaczej główny EAN z kartoteki (bez zer
     * wiodących), a bez używalnego EAN-u ITM8. Kody wagi i sklepu (EAN od 2) i krótkie kody są w każdym sklepie inne,
     * więc łączą się po ITM8.
     */
    static String key(ArticleLinks links, UUID storeId, String itm8, String ean) {
        if (links.linkId(storeId, itm8) != null) {
            return "L" + links.key(storeId, itm8);
        }
        String code = pairEan(ean);
        return code != null ? "E" + code : "I" + itm8;
    }

    /** EAN, po którym łączymy sklepy; kod sklepu albo wagi (od 2), krótki albo nie z cyfr = {@code null}. */
    static String pairEan(String ean) {
        if (ean == null) {
            return null;
        }
        String code = ean.strip().replaceFirst("^0+", "");
        if (code.length() < 8 || !code.chars().allMatch(Character::isDigit)
                || code.length() >= 12 && code.charAt(0) == '2') {
            return null;
        }
        return code;
    }

    private static Data pair(UUID storeId, UUID otherId, Raw raw, ArticleLinks links) {
        Map<String, Item> items = new LinkedHashMap<>();
        Map<String, String> ourKeys = new HashMap<>();
        Map<String, String> theirKeys = new HashMap<>();
        for (Sold sale : raw.ourSales) {
            String key = ourKeys.computeIfAbsent(sale.itm8(), itm8 -> key(links, storeId, itm8, sale.ean()));
            Item item = item(items, key, sale.subfamily(), sale.name(), sale.ean(), sale.brand());
            item.ourItm8 = item.ourItm8 == null ? sale.itm8() : item.ourItm8;
            item.linkId = item.linkId == null ? links.linkId(storeId, sale.itm8()) : item.linkId;
            item.ours.add(sale);
        }
        for (Sold sale : raw.theirSales) {
            String key = theirKeys.computeIfAbsent(sale.itm8(), itm8 -> key(links, otherId, itm8, sale.ean()));
            Item item = item(items, key, sale.subfamily(), sale.name(), sale.ean(), sale.brand());
            item.theirItm8 = item.theirItm8 == null ? sale.itm8() : item.theirItm8;
            item.linkId = item.linkId == null ? links.linkId(otherId, sale.itm8()) : item.linkId;
            item.theirs.add(sale);
        }
        for (Lost loss : raw.ourLosses) {
            String key = ourKeys.computeIfAbsent(loss.itm8(), itm8 -> key(links, storeId, itm8, null));
            Item item = item(items, key, loss.subfamily(), loss.name(), null, loss.brand());
            item.ourItm8 = item.ourItm8 == null ? loss.itm8() : item.ourItm8;
            item.ours.loss = item.ours.loss.add(loss.value());
        }
        for (Lost loss : raw.theirLosses) {
            String key = theirKeys.computeIfAbsent(loss.itm8(), itm8 -> key(links, otherId, itm8, null));
            Item item = item(items, key, loss.subfamily(), loss.name(), null, loss.brand());
            item.theirItm8 = item.theirItm8 == null ? loss.itm8() : item.theirItm8;
            item.theirs.loss = item.theirs.loss.add(loss.value());
        }
        for (Promo promo : raw.ourPromo) {
            Item item = items.get(ourKeys.get(promo.itm8()));
            if (item != null) {
                item.ours.promoQuantity = item.ours.promoQuantity.add(promo.quantity());
            }
        }
        for (Promo promo : raw.theirPromo) {
            Item item = items.get(theirKeys.get(promo.itm8()));
            if (item != null) {
                item.theirs.promoQuantity = item.theirs.promoQuantity.add(promo.quantity());
            }
        }
        for (Item item : items.values()) {
            item.ourPurchase = item.ourItm8 == null ? null : raw.ourPurchases.get(item.ourItm8);
            item.theirPurchase = item.theirItm8 == null ? null : raw.theirPurchases.get(item.theirItm8);
        }
        // Dni gazetki wypadają z porównania: marża jest wtedy celowo niska, a zakup wyrówna baza ceną cesji.
        for (Sold day : raw.ourLeaflet) {
            Item item = items.get(ourKeys.get(day.itm8()));
            if (item != null) {
                item.ours.subtractLeaflet(day);
            }
        }
        for (Sold day : raw.theirLeaflet) {
            Item item = items.get(theirKeys.get(day.itm8()));
            if (item != null) {
                item.theirs.subtractLeaflet(day);
            }
        }
        return new Data(items, raw.names, raw.ourLastSaleDate, raw.theirLastSaleDate);
    }

    /** Likwidacje bez rejonów, których raporty sprzedaży nie liczą (90, 91). */
    private static List<Lost> counted(List<ArticleLoss> losses) {
        return losses.stream().filter(loss -> loss.getSubfamilyCode() == null
                || !RegionGroups.EXCLUDED_FROM_REPORTS.contains(code(loss.getSubfamilyCode(), 2)))
                .map(loss -> new Lost(loss.getItm8(), loss.getSubfamilyCode(), loss.getName(), loss.getBrand(),
                        loss.getLossValue()))
                .toList();
    }

    private static Item item(Map<String, Item> items, String key, String subfamily, String name, String ean,
            String brand) {
        Item item = items.computeIfAbsent(key, Item::new);
        if (item.subfamily.isEmpty() && subfamily != null && !subfamily.isBlank()) {
            item.subfamily = subfamily.strip();
        }
        if (item.name == null) {
            item.name = name;
        }
        if (item.ean == null) {
            item.ean = ean;
        }
        if (item.brand == null) {
            item.brand = brand;
        }
        return item;
    }

    // ---------------------------------------------------------------- liczenie

    /**
     * Reguły raportu. {@code ourStoreGross}, {@code theirStoreGross} = sprzedaż brutto całych sklepów w okresie (bez
     * filtra nomenklatury), do porównania marży w zł sklepów różnej wielkości.
     */
    private record Rules(Basis basis, Thresholds thresholds, Reason reason, BigDecimal ourStoreGross,
            BigDecimal theirStoreGross) {

        /** Marża artykułu w zł jako % sprzedaży brutto całego sklepu. */
        BigDecimal storeShare(Acc acc, BigDecimal storeGross) {
            return storeGross.signum() <= 0 ? null
                    : margin(acc).multiply(HUNDRED).divide(storeGross, 6, RoundingMode.HALF_UP);
        }

        /** Marża % niższa niż u nich, ale marża w zł (wobec wielkości sklepu) nie niższa: taniej, ale zarabiamy więcej. */
        boolean earnsMore(Item item) {
            BigDecimal gap = gap(item);
            if (gap == null || gap.signum() >= 0) {
                return false;
            }
            BigDecimal ours = storeShare(item.ours, ourStoreGross);
            BigDecimal theirs = storeShare(item.theirs, theirStoreGross);
            return ours != null && theirs != null && ours.compareTo(theirs) >= 0;
        }

        BigDecimal margin(Acc acc) {
            return basis == Basis.AFTER_LOSSES ? acc.margin.subtract(acc.loss) : acc.margin;
        }

        BigDecimal percent(Acc acc) {
            return Percent.of(margin(acc), acc.gross);
        }

        BigDecimal gap(Item item) {
            if (!item.comparable()) {
                return null;
            }
            return percent(item.ours).subtract(percent(item.theirs));
        }

        boolean worse(Item item) {
            BigDecimal gap = gap(item);
            if (gap == null || gap.compareTo(thresholds.minGapPoints().negate()) > 0
                    || item.ours.quantity.compareTo(thresholds.minQuantity()) < 0
                    || item.ours.gross.compareTo(thresholds.minSaleValue()) < 0 || earnsMore(item)) {
                return false;
            }
            return reason == null || reasons(item).contains(reason);
        }

        Set<Reason> reasons(Item item) {
            Set<Reason> result = EnumSet.noneOf(Reason.class);
            BigDecimal priceDiff = diffPercent(item.ours.gross, item.ours.quantity, item.theirs.gross,
                    item.theirs.quantity);
            // Zakup po ostatniej cenie z przyjęć (FIFO bywa przesunięte w czasie); bez przyjęć w obu sklepach po FIFO.
            BigDecimal costDiff = purchaseDiff(item);
            if (costDiff == null) {
                costDiff = diffPercent(item.ours.cost, item.ours.quantity, item.theirs.cost, item.theirs.quantity);
            }
            boolean cheaper = priceDiff != null && priceDiff.compareTo(PRICE_REASON_PERCENT.negate()) <= 0;
            if (cheaper) {
                result.add(Reason.PRICE);
            }
            if (costDiff != null && costDiff.compareTo(COST_REASON_PERCENT) >= 0) {
                result.add(Reason.COST);
            }
            // Promocja wyjaśnia tylko niższą cenę: przy tej samej cenie nic nie zmieniła.
            BigDecimal ourPromo = share(item.ours.promoQuantity, item.ours.quantity);
            BigDecimal theirPromo = share(item.theirs.promoQuantity, item.theirs.quantity);
            if (cheaper && ourPromo != null && theirPromo != null
                    && ourPromo.subtract(theirPromo).compareTo(PROMOTION_REASON_POINTS) >= 0) {
                result.add(Reason.PROMOTION);
            }
            if (basis == Basis.AFTER_LOSSES) {
                BigDecimal ourLoss = Percent.of(item.ours.loss, item.ours.gross);
                BigDecimal theirLoss = Percent.of(item.theirs.loss, item.theirs.gross);
                if (ourLoss != null && theirLoss != null
                        && ourLoss.subtract(theirLoss).compareTo(LOSS_REASON_POINTS) >= 0) {
                    result.add(Reason.LOSSES);
                }
            }
            if (result.isEmpty()) {
                result.add(Reason.OTHER);
            }
            return result;
        }

        /** Ile zł tracimy na artykule wobec ich warunków (na plus = tracimy), w podstawie raportu. */
        BigDecimal lost(Item item) {
            if (!item.comparable() || earnsMore(item)) {
                return BigDecimal.ZERO;
            }
            BigDecimal result = priceEffect(item).add(costEffect(item));
            return basis == Basis.AFTER_LOSSES ? result.add(lossEffect(item)) : result;
        }
    }

    static BigDecimal priceEffect(Item item) {
        return perPiece(item.theirs.net, item.theirs.quantity).multiply(item.ours.quantity, MC)
                .subtract(item.ours.net);
    }

    static BigDecimal costEffect(Item item) {
        return item.ours.cost.subtract(perPiece(item.theirs.cost, item.theirs.quantity).multiply(item.ours.quantity,
                MC));
    }

    static BigDecimal lossEffect(Item item) {
        return item.ours.loss.subtract(perPiece(item.theirs.loss, item.theirs.quantity).multiply(item.ours.quantity,
                MC));
    }

    private static BigDecimal perPiece(BigDecimal value, BigDecimal quantity) {
        return quantity.signum() == 0 ? BigDecimal.ZERO : value.divide(quantity, MC);
    }

    /** O ile % nasza wartość za sztukę różni się od ich. */
    private static BigDecimal diffPercent(BigDecimal ours, BigDecimal ourQuantity, BigDecimal theirs,
            BigDecimal theirQuantity) {
        if (ourQuantity.signum() <= 0 || theirQuantity.signum() <= 0) {
            return null;
        }
        BigDecimal their = theirs.divide(theirQuantity, MC);
        if (their.signum() == 0) {
            return null;
        }
        return ours.divide(ourQuantity, MC).subtract(their).multiply(HUNDRED).divide(their, 2, RoundingMode.HALF_UP);
    }

    /** O ile % nasza ostatnia cena zakupu różni się od ich; bez przyjęcia w którymś sklepie {@code null}. */
    static BigDecimal purchaseDiff(Item item) {
        if (item.ourPurchase == null || item.theirPurchase == null || item.theirPurchase.price() == null
                || item.ourPurchase.price() == null || item.theirPurchase.price().signum() <= 0) {
            return null;
        }
        return item.ourPurchase.price().subtract(item.theirPurchase.price()).multiply(HUNDRED)
                .divide(item.theirPurchase.price(), 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal share(BigDecimal part, BigDecimal whole) {
        return whole.signum() <= 0 ? null : Percent.of(part.min(whole), whole);
    }

    private static Comparator<Item> articleOrder(Rules rules) {
        Map<Item, BigDecimal> lost = new HashMap<>();
        Map<Item, Boolean> worse = new HashMap<>();
        Function<Item, BigDecimal> lostOf = item -> lost.computeIfAbsent(item, rules::lost);
        Function<Item, Boolean> worseOf = item -> worse.computeIfAbsent(item, rules::worse);
        return Comparator.comparing((Item item) -> !worseOf.apply(item))
                .thenComparing((Item item) -> !item.paired())
                .thenComparing(lostOf, Comparator.reverseOrder())
                .thenComparing(item -> item.ours.gross.max(item.theirs.gross), Comparator.reverseOrder())
                .thenComparing(item -> item.key);
    }

    /**
     * Pozycja grupy. Różnica marży % (M − M') rozkłada się dokładnie: G = nasza sprzedaż brutto grupy, P = artykuły
     * sprzedane w obu sklepach, M'P = ich marża % na P. Te same artykuły: Σ_P (marża_i − brutto_i × m'_i) / G; udział:
     * Σ_P brutto_i × (m'_i − M'P) / G; tylko u nas: Σ_poza P (marża_i − brutto_i × M'P) / G; tylko u nich: M'P − M'.
     */
    private static Group group(String code, String name, List<Item> all, Rules rules) {
        int suspect = (int) all.stream().filter(Item::suspect).count();
        int leaflet = (int) all.stream().filter(Item::leaflet).count();
        List<Item> items = all;
        Acc ours = new Acc();
        Acc theirs = new Acc();
        Acc theirsPaired = new Acc();
        int paired = 0;
        for (Item item : items) {
            ours.plus(item.ours);
            theirs.plus(item.theirs);
            if (item.paired()) {
                theirsPaired.plus(item.theirs);
                paired++;
            }
        }
        BigDecimal ourPercent = rules.percent(ours);
        BigDecimal theirPercent = rules.percent(theirs);
        BigDecimal gap = ourPercent == null || theirPercent == null ? null : ourPercent.subtract(theirPercent);

        Decomposition decomposition = null;
        if (ours.gross.signum() > 0 && theirs.gross.signum() > 0) {
            BigDecimal theirAll = rules.margin(theirs).divide(theirs.gross, MC);
            BigDecimal theirPairedRate = theirsPaired.gross.signum() > 0
                    ? rules.margin(theirsPaired).divide(theirsPaired.gross, MC) : theirAll;
            BigDecimal same = BigDecimal.ZERO;
            BigDecimal mix = BigDecimal.ZERO;
            BigDecimal oursOnly = BigDecimal.ZERO;
            for (Item item : items) {
                BigDecimal margin = rules.margin(item.ours);
                if (item.paired()) {
                    BigDecimal theirRate = rules.margin(item.theirs).divide(item.theirs.gross, MC);
                    same = same.add(margin.subtract(item.ours.gross.multiply(theirRate, MC)));
                    mix = mix.add(item.ours.gross.multiply(theirRate.subtract(theirPairedRate), MC));
                } else {
                    oursOnly = oursOnly.add(margin.subtract(item.ours.gross.multiply(theirPairedRate, MC)));
                }
            }
            decomposition = new Decomposition(points(same, ours.gross), points(mix, ours.gross),
                    points(oursOnly, ours.gross),
                    theirPairedRate.subtract(theirAll).multiply(HUNDRED).setScale(2, RoundingMode.HALF_UP));
        }

        Acc worseOurs = new Acc();
        Acc worseTheirs = new Acc();
        BigDecimal lost = BigDecimal.ZERO;
        int count = 0;
        int[] reasons = new int[Reason.values().length];
        for (Item item : items) {
            if (!rules.worse(item)) {
                continue;
            }
            count++;
            worseOurs.plus(item.ours);
            worseTheirs.plus(item.theirs);
            lost = lost.add(rules.lost(item));
            for (Reason reason : rules.reasons(item)) {
                reasons[reason.ordinal()]++;
            }
        }
        BigDecimal worseOur = rules.percent(worseOurs);
        BigDecimal worseTheir = rules.percent(worseTheirs);
        Worse worse = new Worse(count, money(lost), money(worseOurs.gross), worseOur, worseTheir,
                worseOur == null || worseTheir == null ? null : worseOur.subtract(worseTheir),
                reasons[Reason.PRICE.ordinal()], reasons[Reason.COST.ordinal()],
                reasons[Reason.PROMOTION.ordinal()], reasons[Reason.LOSSES.ordinal()],
                reasons[Reason.OTHER.ordinal()]);
        return new Group(code, name, side(ours, rules), side(theirs, rules), gap, decomposition, paired, suspect,
                leaflet, worse);
    }

    private static BigDecimal points(BigDecimal value, BigDecimal gross) {
        return value.multiply(HUNDRED).divide(gross, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private static Side side(Acc acc, Rules rules) {
        return new Side(acc.quantity, money(acc.cost), money(acc.gross), money(acc.net), money(acc.loss),
                money(rules.margin(acc)), rules.percent(acc));
    }

    private static Article article(Item item, Rules rules, Now now) {
        boolean paired = item.comparable();
        List<Reason> reasons = paired && rules.gap(item).signum() < 0 && !rules.earnsMore(item)
                ? List.copyOf(rules.reasons(item)) : List.of();
        return new Article(item.key, item.ourItm8, item.theirItm8, item.name, item.ean, item.brand, item.linkId,
                side(item.ours, rules), side(item.theirs, rules), paired, rules.gap(item), rules.worse(item),
                paired && rules.earnsMore(item), rules.storeShare(item.ours, rules.ourStoreGross()),
                rules.storeShare(item.theirs, rules.theirStoreGross()),
                paired ? money(rules.lost(item)) : null, paired ? money(priceEffect(item)) : null,
                paired ? money(costEffect(item)) : null, paired ? money(lossEffect(item)) : null,
                unit(item.ours.gross, item.ours.quantity), unit(item.theirs.gross, item.theirs.quantity),
                diffPercent(item.ours.gross, item.ours.quantity, item.theirs.gross, item.theirs.quantity),
                unit(item.ours.cost, item.ours.quantity), unit(item.theirs.cost, item.theirs.quantity),
                diffPercent(item.ours.cost, item.ours.quantity, item.theirs.cost, item.theirs.quantity),
                share(item.ours.promoQuantity, item.ours.quantity),
                share(item.theirs.promoQuantity, item.theirs.quantity),
                Percent.of(item.ours.loss, item.ours.gross), Percent.of(item.theirs.loss, item.theirs.gross),
                item.ourPurchase, item.theirPurchase, purchaseDiff(item), item.ours.fifoSuspect(item.ourPurchase),
                item.theirs.fifoSuspect(item.theirPurchase), item.ours.leafletQuantity, item.theirs.leafletQuantity,
                reasons,
                now == null ? null : new MarginGapReport.Now(now.ours, now.theirs));
    }

    private static BigDecimal unit(BigDecimal value, BigDecimal quantity) {
        return quantity.signum() <= 0 ? null : value.divide(quantity, 4, RoundingMode.HALF_UP);
    }

    // ---------------------------------------------------------------- stan dziś

    private record Now(MarginGapReport.Shelf ours, MarginGapReport.Shelf theirs) {
    }

    private Map<String, Now> now(UUID storeId, UUID otherId, List<Item> items) {
        Map<String, Product> ours = products(storeId,
                items.stream().map(item -> item.ourItm8).filter(itm8 -> itm8 != null).distinct().toList());
        Map<String, Product> theirs = products(otherId,
                items.stream().map(item -> item.theirItm8).filter(itm8 -> itm8 != null).distinct().toList());
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        Map<String, Now> result = new HashMap<>();
        for (Item item : items) {
            result.put(item.key, new Now(
                    shelf(item.ourItm8 == null ? null : ours.get(item.ourItm8), item.ourPurchase, item.ours, today),
                    shelf(item.theirItm8 == null ? null : theirs.get(item.theirItm8), item.theirPurchase, item.theirs,
                            today)));
        }
        return result;
    }

    private Map<String, Product> products(UUID storeId, List<String> itm8s) {
        if (itm8s.isEmpty()) {
            return Map.of();
        }
        return products.findByStoreIdAndItm8In(storeId, itm8s).stream()
                .collect(Collectors.toMap(Product::getItm8, Function.identity(), (a, b) -> a));
    }

    /** Cena na półce dziś i marża % z niej i ostatniego zakupu (VAT z proporcji sprzedaży brutto do netto w okresie). */
    private static MarginGapReport.Shelf shelf(Product product, Purchase purchase, Acc sold, LocalDate today) {
        if (product == null) {
            return null;
        }
        boolean promo = product.getPromoPrice() != null && product.getPromoTo() != null
                && !product.getPromoTo().isBefore(today);
        BigDecimal price = promo ? product.getPromoPrice() : product.getSalePrice();
        BigDecimal margin = null;
        if (price != null && price.signum() > 0 && purchase != null && purchase.price() != null
                && sold.net.signum() > 0 && sold.gross.signum() > 0) {
            BigDecimal net = price.multiply(sold.net, MC).divide(sold.gross, MC);
            margin = Percent.of(net.subtract(purchase.price()), price);
        }
        return new MarginGapReport.Shelf(product.getSalePrice(), promo ? product.getPromoPrice() : null,
                promo ? product.getPromoTo() : null, margin);
    }

    // ---------------------------------------------------------------- struktury

    private record Data(Map<String, Item> items, Map<String, String> names, LocalDate ourLastSaleDate,
            LocalDate theirLastSaleDate) {
    }

    private record Cached(Raw raw, Instant at) {
    }

    /** Sumy obu sklepów z bazy (bez łączenia artykułów). */
    private record Raw(List<Sold> ourSales, List<Sold> theirSales, List<Lost> ourLosses, List<Lost> theirLosses,
            List<Promo> ourPromo, List<Promo> theirPromo, Map<String, Purchase> ourPurchases,
            Map<String, Purchase> theirPurchases, List<Sold> ourLeaflet, List<Sold> theirLeaflet,
            Map<String, String> names, LocalDate ourLastSaleDate,
            LocalDate theirLastSaleDate) {
    }

    record Sold(String itm8, String subfamily, String name, String ean, String brand, BigDecimal quantity,
            BigDecimal cost, BigDecimal gross, BigDecimal net, BigDecimal margin) {
    }

    record Lost(String itm8, String subfamily, String name, String brand, BigDecimal value) {
    }

    record Promo(String itm8, BigDecimal quantity) {
    }

    /** Sumy artykułu w jednym sklepie. */
    static final class Acc {
        BigDecimal quantity = BigDecimal.ZERO;
        BigDecimal cost = BigDecimal.ZERO;
        BigDecimal gross = BigDecimal.ZERO;
        BigDecimal net = BigDecimal.ZERO;
        BigDecimal margin = BigDecimal.ZERO;
        BigDecimal loss = BigDecimal.ZERO;
        BigDecimal promoQuantity = BigDecimal.ZERO;
        BigDecimal leafletQuantity = BigDecimal.ZERO;

        /** Odejmuje sprzedaż z dni gazetki; te dni były też dniami promocji, więc schodzą też z promocji. */
        void subtractLeaflet(Sold day) {
            quantity = quantity.subtract(day.quantity());
            cost = cost.subtract(day.cost());
            gross = gross.subtract(day.gross());
            net = net.subtract(day.net());
            margin = margin.subtract(day.margin());
            promoQuantity = promoQuantity.subtract(day.quantity()).max(BigDecimal.ZERO);
            leafletQuantity = leafletQuantity.add(day.quantity());
        }

        void add(Sold sale) {
            quantity = quantity.add(sale.quantity());
            cost = cost.add(sale.cost());
            gross = gross.add(sale.gross());
            net = net.add(sale.net());
            margin = margin.add(sale.margin());
        }

        void plus(Acc other) {
            quantity = quantity.add(other.quantity);
            cost = cost.add(other.cost);
            gross = gross.add(other.gross);
            net = net.add(other.net);
            margin = margin.add(other.margin);
            loss = loss.add(other.loss);
            promoQuantity = promoQuantity.add(other.promoQuantity);
            leafletQuantity = leafletQuantity.add(other.leafletQuantity);
        }

        /** Koszt FIFO za sztukę różny od ostatniego zakupu o ponad {@link #FIFO_TOLERANCE}: gratis albo starsze dostawy. */
        boolean fifoSuspect(Purchase purchase) {
            if (quantity.signum() <= 0 || purchase == null || purchase.price() == null
                    || purchase.price().signum() <= 0) {
                return false;
            }
            BigDecimal fifo = cost.divide(quantity, MC);
            BigDecimal deviation = fifo.subtract(purchase.price()).abs().divide(purchase.price(), MC);
            return deviation.compareTo(FIFO_TOLERANCE) > 0;
        }
    }

    /** Wiersz artykułu: nasza i ich strona (połączone po ITM8 albo połączeniach artykułów sklepów). */
    static final class Item {
        final String key;
        String subfamily = "";
        String name;
        String ean;
        String brand;
        String ourItm8;
        String theirItm8;
        UUID linkId;
        Purchase ourPurchase;
        Purchase theirPurchase;
        final Acc ours = new Acc();
        final Acc theirs = new Acc();

        Item(String key) {
            this.key = key;
        }

        /** Sprzedany w obu sklepach (ilość i sprzedaż brutto na plusie). */
        boolean paired() {
            return ours.quantity.signum() > 0 && ours.gross.signum() > 0 && theirs.quantity.signum() > 0
                    && theirs.gross.signum() > 0;
        }

        /** Koszt FIFO wyraźnie inny niż ostatni zakup w którymkolwiek sklepie (gratis, starsze dostawy): informacja. */
        boolean suspect() {
            return ours.fifoSuspect(ourPurchase) || theirs.fifoSuspect(theirPurchase);
        }

        /** Po odjęciu dni gazetki nic nie zostało w żadnym sklepie. */
        boolean empty() {
            return ours.quantity.signum() == 0 && ours.gross.signum() == 0 && ours.loss.signum() == 0
                    && theirs.quantity.signum() == 0 && theirs.gross.signum() == 0 && theirs.loss.signum() == 0;
        }

        /** Miał dni gazetki w którymkolwiek sklepie (odjęte od sprzedaży). */
        boolean leaflet() {
            return ours.leafletQuantity.signum() != 0 || theirs.leafletQuantity.signum() != 0;
        }

        /**
         * Sprzedany w obu sklepach: taki porównujemy. Koszt FIFO inny niż ostatni zakup to zwykle gratis albo
         * wcześniejsze dostawy w innej cenie, czyli prawdziwy koszt sklepu, więc go nie wykluczamy.
         */
        boolean comparable() {
            return paired();
        }
    }
}
