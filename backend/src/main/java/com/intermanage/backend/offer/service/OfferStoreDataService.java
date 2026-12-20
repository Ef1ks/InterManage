package com.intermanage.backend.offer.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.intermanage.backend.cadtop.dto.CadPrices;
import com.intermanage.backend.cadtop.service.CadPriceService;
import com.intermanage.backend.common.component.HeavyQueries;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.offer.entity.OfferProduct;
import com.intermanage.backend.offer.repository.OfferProductRepository;
import com.intermanage.backend.offer.repository.OfferStoreRepository;
import com.intermanage.backend.offer.repository.OfferStoreRepository.DayDelivery;
import com.intermanage.backend.offer.repository.OfferStoreRepository.StoreArticle;
import com.intermanage.backend.pricecheck.service.PriceCheckService;
import com.intermanage.backend.sales.component.InStockSales;
import com.intermanage.backend.sales.repository.MissingAssortmentRepository;
import com.intermanage.backend.sales.repository.MissingAssortmentRepository.DaySale;
import com.intermanage.backend.sales.repository.StockGapRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Co każdy sklep wie o towarach z ofert: stan, rotacja w dniach na stanie, cena sprzedaży, dostawy z pół roku i
 * cadencier. Dla kilkunastu tysięcy towarów to kilka ciężkich zapytań, więc wynik czeka w pamięci, jeden na sklep (ten
 * sam dla niego i dla sklepów zaprzyjaźnionych): po {@link #FRESH} pokazujemy dotychczasowy i liczymy nowy w tle, a po
 * wczytaniu oferty od nowa.
 */
@Service
public class OfferStoreDataService {

    private static final BigDecimal PLACEHOLDER = new BigDecimal("0.01");
    private static final Logger log = LoggerFactory.getLogger(OfferStoreDataService.class);

    private static final Duration FRESH = Duration.ofMinutes(30);
    /** Starszych danych nie pokazujemy: kartoteka i sprzedaż są już z innego dnia. */
    private static final Duration USABLE = Duration.ofHours(12);
    private static final int DELIVERY_MONTHS = 6;
    /** Z ilu dni wstecz odtwarzamy okresy na stanie (jak {@code InStockRotationService}). */
    private static final int HISTORY_DAYS = 365;
    private static final Executor BACKGROUND = task -> Thread.ofVirtual().name("offer-store-data").start(task);

    private final OfferProductRepository products;
    private final OfferStoreRepository repository;
    private final MissingAssortmentRepository sales;
    private final StockGapRepository stockGaps;
    private final CadPriceService cadPrices;
    private final StoreRepository stores;
    private final HeavyQueries heavy;
    private final boolean warmUp;

    private final AtomicLong productsVersion = new AtomicLong();
    private final AtomicLong catalogVersion = new AtomicLong();
    private volatile Offered offered;
    private final Map<UUID, Loaded> loaded = new ConcurrentHashMap<>();
    private final Map<UUID, Loading> loading = new ConcurrentHashMap<>();

    public OfferStoreDataService(OfferProductRepository products, OfferStoreRepository repository,
            MissingAssortmentRepository sales, StockGapRepository stockGaps,
            CadPriceService cadPrices, StoreRepository stores, HeavyQueries heavy,
            @Value("${app.offers.warm-up:true}") boolean warmUp) {
        this.products = products;
        this.repository = repository;
        this.sales = sales;
        this.stockGaps = stockGaps;
        this.cadPrices = cadPrices;
        this.stores = stores;
        this.heavy = heavy;
        this.warmUp = warmUp;
    }

    /**
     * Artykuł sklepu. {@code weekly}: sprzedaż tygodniowa w dniach na stanie (pusta bez dostaw albo sprzedaży),
     * {@code deliveries}: ostatnia dostawa od każdego dostawcy z pół roku, od najnowszej.
     */
    public record StoreItem(String itm8, String name, BigDecimal stock, BigDecimal purchasePrice, BigDecimal salePrice,
            boolean cadencier, BigDecimal cadencierPrice, BigDecimal weekly, Integer inStockDays,
            List<StoreDelivery> deliveries) {

        /** Wielopak przeliczony na sztuki: ceny dzielone, ilości mnożone. */
        StoreItem perPiece(int pieces) {
            return new StoreItem(itm8, name, times(stock, pieces), each(purchasePrice, pieces),
                    each(salePrice, pieces), cadencier, each(cadencierPrice, pieces), times(weekly, pieces),
                    inStockDays, deliveries.stream().map(row -> new StoreDelivery(row.supplierName(), row.date(),
                            each(row.price(), pieces), times(row.quantity(), pieces), row.base())).toList());
        }

        private static BigDecimal each(BigDecimal value, int pieces) {
            return value == null ? null : value.divide(BigDecimal.valueOf(pieces), 4, RoundingMode.HALF_UP);
        }

        private static BigDecimal times(BigDecimal value, int pieces) {
            return value == null ? null : value.multiply(BigDecimal.valueOf(pieces));
        }
    }

    /** {@code base}: dostawa z bazy (538, 88110). */
    public record StoreDelivery(String supplierName, LocalDate date, BigDecimal price, BigDecimal quantity,
            boolean base) {
    }

    private record Offered(long version, List<OfferProduct> products) {
    }

    private record Loaded(long version, Instant at, Map<String, StoreItem> items) {
    }

    private record Loading(long version, CompletableFuture<Map<String, StoreItem>> future) {
    }

    /** Aktywne towary hurtowni z listy. */
    public List<OfferProduct> offered() {
        long version = productsVersion.get();
        Offered current = offered;
        if (current == null || current.version() != version) {
            current = new Offered(version, products.findOffered());
            offered = current;
        }
        return current.products();
    }

    /** Zmieniły się podrodziny albo lista hurtowni: towary te same, dane sklepów zostają. */
    public void productsChanged() {
        productsVersion.incrementAndGet();
    }

    /** Doszły nowe towary: dane sklepów trzeba policzyć od nowa. */
    public void catalogChanged() {
        catalogVersion.incrementAndGet();
        productsVersion.incrementAndGet();
    }

    /** Artykuły sklepu po kluczu towaru (EAN bez zer wiodących). */
    public Map<String, StoreItem> of(UUID storeId) {
        Loaded current = loaded.get(storeId);
        if (current != null && current.version() == catalogVersion.get()) {
            Duration age = Duration.between(current.at(), Instant.now());
            if (age.compareTo(FRESH) < 0) {
                return current.items();
            }
            if (age.compareTo(USABLE) < 0) {
                load(storeId);
                return current.items();
            }
        }
        try {
            return load(storeId).join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw e;
        }
    }

    /** Liczy naraz kilka sklepów: {@link #of} po kolei czeka już tylko na najwolniejszy. */
    public void prepare(List<UUID> storeIds) {
        storeIds.stream().filter(id -> {
            Loaded current = loaded.get(id);
            return current == null || current.version() != catalogVersion.get();
        }).forEach(this::load);
    }

    /** Po wczytaniu oferty i po starcie: dane wszystkich sklepów, żeby nikt nie czekał przy pierwszym otwarciu. */
    public void warmUp() {
        if (!warmUp) {
            return;
        }
        for (Store store : stores.findActiveOrdered()) {
            try {
                of(store.getId());
            } catch (RuntimeException e) {
                log.warn("Oferty: dane sklepu {} niepoliczone", store.getNumber(), e);
            }
        }
    }

    /** Jedno liczenie na sklep naraz; drugie żądanie czeka na pierwsze. */
    private CompletableFuture<Map<String, StoreItem>> load(UUID storeId) {
        long version = catalogVersion.get();
        return loading.compute(storeId, (id, running) -> {
            if (running != null && running.version() == version && !running.future().isDone()) {
                return running;
            }
            return new Loading(version, CompletableFuture.supplyAsync(() -> {
                Map<String, StoreItem> items = compute(storeId);
                loaded.put(storeId, new Loaded(version, Instant.now(), items));
                return items;
            }, BACKGROUND));
        }).future();
    }

    private Map<String, StoreItem> compute(UUID storeId) {
        long start = System.nanoTime();
        String[] keys = offered().stream().map(OfferProduct::getItemKey).filter(OfferStoreDataService::shared)
                .distinct().toArray(String[]::new);
        if (keys.length == 0) {
            return Map.of();
        }
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        List<StoreArticle> articles = heavy.run(() -> repository.findArticles(storeId, keys, today));
        List<String> itm8s = articles.stream().map(StoreArticle::getItm8).distinct().toList();
        if (itm8s.isEmpty()) {
            return Map.of();
        }
        LocalDate lastSale = stockGaps.findLastSaleDate(storeId).orElse(today.minusDays(1));
        LocalDate from = lastSale.minusDays(HISTORY_DAYS);
        Map<String, List<DayDelivery>> received = heavy.run(() -> repository.findDayDeliveries(storeId,
                from.atStartOfDay(), articles.stream().map(StoreArticle::getItm8).toArray(String[]::new),
                articles.stream().map(StoreArticle::getKey).toArray(String[]::new)))
                .stream().collect(Collectors.groupingBy(DayDelivery::getItm8));
        Map<String, InStockSales.Result> inStock = inStock(storeId, received, from, lastSale);
        CadPrices cadencier = cadPrices.current(storeId,
                articles.stream().filter(StoreArticle::getCadencier).map(StoreArticle::getItm8).distinct().toList());
        Map<String, StoreItem> items = new HashMap<>();
        for (StoreArticle article : articles) {
            InStockSales.Result sold = inStock.get(article.getItm8());
            CadPrices.Price price = article.getCadencier() ? cadencier.of(article.getItm8()) : null;
            items.put(article.getKey(), new StoreItem(article.getItm8(), article.getName(), article.getStock(),
                    real(article.getPurchasePrice()), article.getSalePrice(), article.getCadencier(),
                    price != null ? real(price.purchasePrice()) : null, sold != null ? sold.weekly() : null,
                    sold != null ? sold.days() : null, latest(received.getOrDefault(article.getItm8(), List.of()), today)));
        }
        log.info("Oferty: dane sklepu {} dla {} artykułów w {} ms", storeId, items.size(),
                (System.nanoTime() - start) / 1_000_000);
        return items;
    }

    /** Sprzedaż w dniach na stanie: od dostawy do ostatniej sprzedaży przed kolejną ({@link InStockSales}). */
    private Map<String, InStockSales.Result> inStock(UUID storeId, Map<String, List<DayDelivery>> received,
            LocalDate from, LocalDate lastSale) {
        if (received.isEmpty()) {
            return Map.of();
        }
        Map<String, NavigableMap<LocalDate, BigDecimal>> daily = new HashMap<>();
        for (DaySale sale : heavy.run(() -> sales.findDailySales(storeId, from, lastSale,
                received.keySet().toArray(String[]::new)))) {
            daily.computeIfAbsent(sale.getItm8(), key -> new TreeMap<>()).merge(sale.getDay(), sale.getQuantity(),
                    BigDecimal::add);
        }
        Map<String, InStockSales.Result> result = new HashMap<>();
        received.forEach((itm8, rows) -> {
            NavigableMap<LocalDate, BigDecimal> sold = daily.get(itm8);
            if (sold != null) {
                NavigableMap<LocalDate, Boolean> days = new TreeMap<>();
                rows.forEach(row -> days.put(row.getDay(), true));
                InStockSales.Result total = InStockSales.history(days, sold, lastSale).total();
                if (total != null) {
                    result.put(itm8, total);
                }
            }
        });
        return result;
    }

    /** Ostatnie przyjęcie od każdego dostawcy z pół roku, od najnowszego. */
    private static List<StoreDelivery> latest(List<DayDelivery> rows, LocalDate today) {
        LocalDate since = today.minusMonths(DELIVERY_MONTHS);
        Set<String> suppliers = new HashSet<>();
        return rows.stream()
                .filter(row -> row.getPurchase() && !row.getDay().isBefore(since) && row.getPurchaseValue().signum() > 0)
                .sorted(Comparator.comparing(DayDelivery::getDay).reversed())
                .filter(row -> suppliers.add(row.getSupplierCode().isEmpty() ? row.getSupplierName()
                        : row.getSupplierCode()))
                .map(row -> new StoreDelivery(row.getSupplierName(), row.getDay(),
                        row.getPurchaseValue().divide(row.getQuantity(), 4, RoundingMode.HALF_UP), row.getQuantity(),
                        PriceCheckService.BASE_SUPPLIER_CODES.contains(row.getSupplierCode())))
                .filter(row -> real(row.price()) != null)
                .toList();
    }

    /** Cena zakupu 0,01 zł w kartotece i na bonach to wypełniacz (np. ekspozytory), nie prawdziwa cena. */
    private static BigDecimal real(BigDecimal price) {
        return price == null || price.compareTo(PLACEHOLDER) <= 0 ? null : price;
    }

    /**
     * Czy kod znaczy to samo w każdym sklepie. Kody 2… (13 i 8 cyfr) nadaje sklep albo waga, a klucze bez EAN-u
     * ({@code nr:}, {@code nazwa:}) zna tylko hurtownia.
     */
    static boolean shared(String key) {
        return key.matches("[0-9]+") && !key.matches("2([0-9]{7}|[0-9]{12})");
    }
}
