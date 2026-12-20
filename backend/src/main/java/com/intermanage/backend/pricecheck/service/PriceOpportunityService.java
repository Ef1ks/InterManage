package com.intermanage.backend.pricecheck.service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.ai.component.AiUsageMeter;
import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.HeavyQueries;
import com.intermanage.backend.common.component.Margin;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.entity.PriceRoundingRule;
import com.intermanage.backend.dataentry.service.PriceRoundingService;
import com.intermanage.backend.nomenclature.entity.Nomenclature;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.product.dto.ArticleLinkSource;
import com.intermanage.backend.product.dto.ArticleLinksChanged;
import com.intermanage.backend.pricecheck.component.PriceOpportunityModel;
import com.intermanage.backend.pricecheck.dto.PriceOpportunityReport;
import com.intermanage.backend.pricecheck.dto.PriceOpportunityReport.Evidence;
import com.intermanage.backend.pricecheck.dto.PurchasePriceComparison;
import com.intermanage.backend.pricecheck.entity.PriceOpportunityConfidence;
import com.intermanage.backend.pricecheck.entity.PriceOpportunityNote;
import com.intermanage.backend.pricecheck.mapper.PriceCheckMapper;
import com.intermanage.backend.pricecheck.repository.PriceOpportunityNoteRepository;
import com.intermanage.backend.pricecheck.repository.ShelfPriceRepository;
import com.intermanage.backend.promotion.service.PromotionReportService;
import com.intermanage.backend.sales.component.RegionGroups;
import com.intermanage.backend.sales.repository.SaleRepository;
import com.intermanage.backend.store.dto.StoreSummary;
import com.intermanage.backend.store.service.StoreService;

/**
 * Okazje cenowe. Najpierw mocne artykuły sklepu: czołówka według sztuk albo sprzedaży brutto poza dniami promocji
 * i gazetki, w większości sprzedawane bez promocji i w każdym z ostatnich pełnych miesięcy. Dla nich serwer szuka
 * dowodów, liczb i propozycji bez AI:
 * <ul>
 * <li>podwyżka: inne sklepy użytkownika sprzedają ten towar drożej i dalej go sprzedają ({@link Evidence#MARKET}),
 * nasza wcześniejsza trwała podwyżka nie obniżyła sprzedaży ({@link Evidence#HISTORY}) albo marża jest poniżej
 * wymaganej ({@link Evidence#LOW_MARGIN}, słabszy dowód). Podwyżka, po której sprzedaż wyraźnie spadła, wyklucza
 * propozycję;</li>
 * <li>tańszy zakup: najtańsza ostatnia dostawa od dostawcy w innym sklepie (albo u nas od innego dostawcy), nie
 * starsza niż {@link #OFFER_MAX_AGE_DAYS} dni przed naszym ostatnim zakupem. Dawna cena to zwykle inflacja, nie
 * okazja, a różnica cen samej bazy (oba zakupy z bazy) wyrównuje się sama.</li>
 * </ul>
 * Model AI tylko uzasadnia gotowe wiersze ({@link #notes}): jedno zapytanie na paczkę widocznych wierszy, a odpowiedź
 * zapisuje się po skrócie faktów ({@code price_opportunity_notes}), więc te same fakty nie idą do modelu drugi raz.
 * Wynik liczenia czeka w pamięci {@link #CACHE_MINUTES} minut (filtry, uzasadnienia i asystent bez zapytań).
 */
@Service
public class PriceOpportunityService {

    private static final Logger log = LoggerFactory.getLogger(PriceOpportunityService.class);

    /** Okresy sprzedaży do wyboru (dni do ostatniego dnia sprzedaży). */
    public static final List<Integer> PERIODS = List.of(60, 90, 180);
    public static final int DEFAULT_DAYS = 90;
    /** Uzasadnień na jedno zapytanie do modelu. */
    public static final int NOTE_BATCH = 20;

    /** Zakupy z ostatnich dni do dziś, we wszystkich sklepach. */
    static final int PURCHASE_DAYS = 90;
    /** Ile artykułów z każdego rankingu (sztuki, sprzedaż brutto) poza promocją sprawdzamy. */
    static final int STRONG_LIMIT = 400;
    /** Mocny artykuł sprzedaje co najmniej tyle sztuk na miesiąc poza promocją. */
    static final BigDecimal MIN_MONTHLY = BigDecimal.valueOf(8);
    /** I co najmniej tyle % sztuk poza promocją. */
    static final BigDecimal MIN_REGULAR_SHARE = BigDecimal.valueOf(70);
    /** Pełnych miesięcy ze sprzedażą (od ostatniego wstecz), żeby artykuł był stały. */
    static final int STEADY_MONTHS = 3;
    /** Najsłabszy z ostatnich miesięcy ma co najmniej tyle średniej, inaczej to skok, a nie stała sprzedaż. */
    static final BigDecimal STEADY_FLOOR = new BigDecimal("0.4");
    static final int HISTORY_MONTHS = 13;
    /** Inny sklep jest droższy, gdy cena wyższa o 3% i co najmniej 10 gr. */
    static final BigDecimal MARKET_STEP = new BigDecimal("1.03");
    static final BigDecimal MARKET_MIN_DIFFERENCE = new BigDecimal("0.10");
    /** Podwyżka w historii: typowa cena wyższa o 3% od dwóch poprzednich miesięcy i utrzymana w następnym. */
    static final BigDecimal HISTORY_STEP = new BigDecimal("1.03");
    static final BigDecimal HISTORY_KEPT = new BigDecimal("0.98");
    static final int HISTORY_MIN_DAYS = 8;
    /** Sprzedaż po podwyżce: od 92% wcześniejszej = utrzymana, poniżej 85% = spadła. */
    static final BigDecimal HELD = new BigDecimal("0.92");
    static final BigDecimal DROPPED = new BigDecimal("0.85");
    /** Najwyżej o tyle podnosimy cenę za innym sklepem, o tyle przy samej historii i przy samej marży. */
    static final BigDecimal MAX_MARKET_RAISE = new BigDecimal("1.15");
    static final BigDecimal HISTORY_RAISE = new BigDecimal("1.04");
    static final BigDecimal MAX_MARGIN_RAISE = new BigDecimal("1.06");
    /** Oferta zakupu: taniej o 4% i co najmniej 3 gr, nie starsza niż 45 dni przed naszym zakupem. */
    static final BigDecimal CHEAPER = new BigDecimal("0.96");
    static final BigDecimal MIN_SAVING = new BigDecimal("0.03");
    static final int OFFER_MAX_AGE_DAYS = 45;
    /** Jednorazowa dostawa: cena poniżej 85% mediany pozostałych dostaw sklepu albo partia ponad 5 razy większa. */
    static final BigDecimal ONE_OFF_PRICE = new BigDecimal("0.85");
    static final BigDecimal ONE_OFF_QUANTITY = BigDecimal.valueOf(5);
    /** Ostatnich dostaw (wszystkie sklepy) przy tańszym zakupie. */
    static final int RECENT_DELIVERIES = 8;
    /** Wierszy, w których taniej było tylko jednorazowo. */
    static final int ONE_OFF_ROW_LIMIT = 50;
    static final int ROW_LIMIT = 150;
    /** Odwrotność: tyle artykułów, którym cena odebrała klientów. */
    static final int LOWER_ROW_LIMIT = 100;
    /** Kandydaci do obniżki: po obrocie, co najmniej tyle sztuk na miesiąc (po utracie klientów sprzedają mniej). */
    static final int LOWER_LIMIT = 1500;
    static final BigDecimal MIN_LOWER_MONTHLY = BigDecimal.valueOf(3);
    /** Inny sklep sprzedaje względnie więcej: sztuki na złotówkę obrotu sklepu co najmniej 1,3 raza nasze. */
    static final BigDecimal MORE_DEMAND = new BigDecimal("1.3");
    /** Szacunek powrotu sprzedaży za innym sklepem najwyżej półtora raza. */
    static final BigDecimal MAX_RECOVERY = new BigDecimal("1.5");
    /** Cena dalej po podwyżce: najwyżej 3% niższa niż po niej. */
    static final BigDecimal STILL_RAISED = new BigDecimal("0.97");
    /**
     * Rejony i rodziny pomijane jak w przepłaconych: mięso, drób, garmażerka, owoce i warzywa (ceny skaczą z dnia na
     * dzień) i papierosy (cena na banderoli).
     */
    static final List<String> SKIPPED_NOMENCLATURES = List.of("24", "26", "36", "46", "1401", "3901");

    private static final int CACHE_MINUTES = 10;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal DAYS_IN_MONTH = new BigDecimal("30.4375");
    private static final MathContext MATH = MathContext.DECIMAL64;
    private static final List<BigDecimal> VAT_RATES = List.of(BigDecimal.ZERO, BigDecimal.valueOf(5),
            BigDecimal.valueOf(8), BigDecimal.valueOf(23));
    private static final Set<String> BASE_SUPPLIERS = Set.of("538", "88110");
    private static final BigDecimal GROSZ = new BigDecimal("0.01");
    private static final BigDecimal TEN_GROSZY = new BigDecimal("0.10");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d.MM.yyyy");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MM.yyyy");
    /** Zmiana instrukcji modelu = nowa wersja, żeby stare uzasadnienia nie wracały. */
    private static final String FACTS_VERSION = "v1";

    public record Request(int days, List<String> nomenclatures) {
    }

    private final SaleRepository sales;
    private final ShelfPriceRepository shelfPrices;
    private final NomenclatureRepository nomenclatures;
    private final PriceOpportunityNoteRepository notes;
    private final PurchasePriceComparisonService purchasePrices;
    private final LowMarginService lowMargins;
    private final PriceRoundingService rounding;
    private final StoreService storeService;
    private final AppUserRepository users;
    private final PriceOpportunityModel model;
    private final PriceCheckMapper mapper;
    private final TransactionTemplate readOnly;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<Computed>> loading = new ConcurrentHashMap<>();
    /** Rośnie przy każdej zmianie połączeń artykułów: wynik liczony przed nią nie trafia pod nowy klucz pamięci. */
    private final AtomicLong linksVersion = new AtomicLong();
    /** Uzasadnienia sklepu powstają po kolei, więc drugie żądanie z tymi samymi wierszami bierze je z bazy. */
    private final Map<UUID, Object> noteLocks = new ConcurrentHashMap<>();
    private final HeavyQueries heavy;

    public PriceOpportunityService(SaleRepository sales, ShelfPriceRepository shelfPrices,
            NomenclatureRepository nomenclatures, PriceOpportunityNoteRepository notes,
            PurchasePriceComparisonService purchasePrices, LowMarginService lowMargins, PriceRoundingService rounding,
            StoreService storeService, AppUserRepository users, PriceOpportunityModel model, PriceCheckMapper mapper,
            PlatformTransactionManager transactions, HeavyQueries heavy) {
        this.heavy = heavy;
        this.sales = sales;
        this.shelfPrices = shelfPrices;
        this.nomenclatures = nomenclatures;
        this.notes = notes;
        this.purchasePrices = purchasePrices;
        this.lowMargins = lowMargins;
        this.rounding = rounding;
        this.storeService = storeService;
        this.users = users;
        this.model = model;
        this.mapper = mapper;
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
    }

    /** Raport z zapisanymi już uzasadnieniami; brakujące dopisuje {@link #notes}. */
    public PriceOpportunityReport report(UUID storeId, UUID userId, Request request) {
        Computed computed = computed(storeId, userId, checkDays(request.days()));
        List<String> codes = request.nomenclatures() == null ? List.of()
                : request.nomenclatures().stream().map(code -> code.replaceAll("\\D", ""))
                        .filter(code -> !code.isEmpty()).toList();
        List<Built> rows = computed.rows.stream()
                .filter(row -> codes.isEmpty() || (row.row.nomenclature() != null
                        && codes.stream().anyMatch(row.row.nomenclature()::startsWith)))
                .toList();
        Map<String, PriceOpportunityReport.Note> saved = saved(storeId, rows);
        return new PriceOpportunityReport(computed.from, computed.to, computed.purchasesFrom, computed.strongCount,
                model.available(), computed.stores,
                rows.stream().map(row -> withNote(row.row, saved.get(row.hash))).toList());
    }

    /**
     * Uzasadnienia wierszy {@code itm8s} (najwyżej {@link #NOTE_BATCH}): zapisane z bazy, brakujące jednym zapytaniem
     * do modelu. Bez skonfigurowanego modelu tylko zapisane.
     */
    public List<PriceOpportunityReport.NoteItem> notes(UUID storeId, UUID userId, int days, List<String> itm8s) {
        Computed computed = computed(storeId, userId, checkDays(days));
        Set<String> wanted = itm8s == null ? Set.of() : new LinkedHashSet<>(itm8s);
        if (wanted.size() > NOTE_BATCH) {
            throw ApiException.badRequest("Najwyżej " + NOTE_BATCH + " artykułów naraz");
        }
        List<Built> rows = computed.rows.stream().filter(row -> wanted.contains(row.row.itm8())).toList();
        Map<String, PriceOpportunityReport.Note> found;
        synchronized (noteLocks.computeIfAbsent(storeId, id -> new Object())) {
            found = new HashMap<>(saved(storeId, rows));
            List<Built> missing = rows.stream().filter(row -> !found.containsKey(row.hash)).toList();
            if (!missing.isEmpty() && model.available()) {
                found.putAll(ask(storeId, userId, missing));
            }
        }
        return rows.stream().filter(row -> found.containsKey(row.hash))
                .map(row -> new PriceOpportunityReport.NoteItem(row.row.itm8(), found.get(row.hash))).toList();
    }

    /** Fakty wierszy dla asystenta: te same co do uzasadnień, z zapisanym uzasadnieniem, gdy jest. */
    public List<Summary> summary(UUID storeId, UUID userId, Request request, int limit) {
        PriceOpportunityReport report = report(storeId, userId, request);
        Computed computed = computed(storeId, userId, checkDays(request.days()));
        Map<String, String> facts = computed.rows.stream()
                .collect(Collectors.toMap(row -> row.row.itm8(), row -> row.facts, (a, b) -> a));
        return report.rows().stream().limit(limit)
                .map(row -> new Summary(row, facts.get(row.itm8()))).toList();
    }

    /** Wiersz raportu z faktami w jednej linii. */
    public record Summary(PriceOpportunityReport.Row row, String facts) {
    }

    private static int checkDays(int days) {
        if (!PERIODS.contains(days)) {
            throw ApiException.badRequest("Okres sprzedaży: " + PERIODS.stream().map(String::valueOf)
                    .collect(Collectors.joining(", ")) + " dni");
        }
        return days;
    }

    private static PriceOpportunityReport.Row withNote(PriceOpportunityReport.Row row,
            PriceOpportunityReport.Note note) {
        return new PriceOpportunityReport.Row(row.itm8(), row.ean(), row.name(), row.brand(), row.nomenclature(),
                row.strength(), row.raise(), row.purchase(), row.lower(), row.monthlyGain(), row.months(), note,
                row.link());
    }

    private Map<String, PriceOpportunityReport.Note> saved(UUID storeId, List<Built> rows) {
        if (rows.isEmpty()) {
            return Map.of();
        }
        List<String> hashes = rows.stream().map(row -> row.hash).toList();
        return readOnly.execute(status -> notes.findByStoreIdAndFactsHashIn(storeId, hashes).stream()
                .collect(Collectors.toMap(PriceOpportunityNote::getFactsHash, mapper::toNote, (a, b) -> a)));
    }

    /** Jedno zapytanie do modelu na brakujące wiersze; zapis bez transakcji na czas zapytania. */
    private Map<String, PriceOpportunityReport.Note> ask(UUID storeId, UUID userId, List<Built> missing) {
        List<PriceOpportunityModel.Answer> answers;
        try {
            answers = AiUsageMeter.call(AiUsageMeter.scope(storeId, userId),
                    () -> model.explain(missing.stream().map(row -> row.facts).toList()));
        } catch (GeminiJsonClient.Unavailable e) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Model nie uzasadnił okazji cenowych", e);
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Model AI nie odpowiedział, spróbuj jeszcze raz");
        }
        List<PriceOpportunityNote> created = new ArrayList<>();
        for (int i = 0; i < missing.size() && i < answers.size(); i++) {
            PriceOpportunityModel.Answer answer = answers.get(i);
            if (answer != null) {
                Built row = missing.get(i);
                created.add(new PriceOpportunityNote(storeId, row.row.itm8(), row.hash, answer.why(),
                        answer.caution(), answer.confidence()));
            }
        }
        notes.saveAll(created);
        return created.stream().collect(Collectors.toMap(PriceOpportunityNote::getFactsHash, mapper::toNote));
    }

    // --- liczenie ---

    private record Cached(Computed data, Instant at) {
    }

    private record Computed(LocalDate from, LocalDate to, LocalDate purchasesFrom, int strongCount,
            List<PriceOpportunityReport.Store> stores, List<Built> rows) {
    }

    /** Wiersz z faktami dla modelu ({@code facts}) i ich skrótem. */
    private record Built(PriceOpportunityReport.Row row, String facts, String hash) {
    }

    /** Połączenie artykułów zmienia sklepy porównania i przyjęcia wiersza, więc raport liczy się od nowa. */
    @TransactionalEventListener(fallbackExecution = true)
    void linksChanged(ArticleLinksChanged event) {
        linksVersion.incrementAndGet();
        cache.clear();
    }

    private Computed computed(UUID storeId, UUID userId, int days) {
        String key = storeId + "|" + userId + "|" + days + "|" + linksVersion.get();
        Instant now = Instant.now();
        Cached cached = cache.get(key);
        if (cached != null && Duration.between(cached.at, now).toMinutes() < CACHE_MINUTES) {
            return cached.data;
        }
        CompletableFuture<Computed> mine = new CompletableFuture<>();
        CompletableFuture<Computed> running = loading.putIfAbsent(key, mine);
        if (running != null) {
            try {
                return running.join();
            } catch (CompletionException e) {
                throw e.getCause() instanceof RuntimeException runtime ? runtime : e;
            }
        }
        try {
            long started = System.nanoTime();
            Computed data = compute(storeId, userId, days);
            log.info("Okazje cenowe sklepu {} za {} dni policzone w {} ms", storeId, days,
                    (System.nanoTime() - started) / 1_000_000);
            cache.entrySet().removeIf(entry -> Duration.between(entry.getValue().at, now).toMinutes()
                    >= CACHE_MINUTES);
            cache.put(key, new Cached(data, Instant.now()));
            mine.complete(data);
            return data;
        } catch (RuntimeException e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            loading.remove(key, mine);
        }
    }

    /** Sprzedaż artykułu w okresie z udziałem dni promocji. */
    private record Sold(String itm8, String subfamily, String name, String ean, String brand, BigDecimal quantity,
            BigDecimal cost, BigDecimal gross, BigDecimal net, BigDecimal regular) {

        BigDecimal regularGross() {
            return quantity.signum() > 0 ? gross.multiply(regular).divide(quantity, MATH) : BigDecimal.ZERO;
        }

        BigDecimal regularShare() {
            return regular.multiply(HUNDRED).divide(quantity, 1, RoundingMode.HALF_UP);
        }
    }

    private Computed compute(UUID storeId, UUID userId, int days) {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        LocalDate purchasesFrom = today.minusDays(PURCHASE_DAYS - 1L);
        LocalDate to = readOnly.execute(status -> sales.findCoverage(storeId).getLastDate());
        List<StoreSummary> stores = readOnly.execute(status -> {
            AppUser user = users.findById(userId).orElseThrow(() -> ApiException.forbidden("Brak dostępu"));
            return storeService.accessibleStores(user);
        });
        List<StoreSummary> ordered = new ArrayList<>(stores);
        ordered.sort(Comparator.comparing((StoreSummary store) -> !store.id().equals(storeId)));
        List<PriceOpportunityReport.Store> storeDtos = ordered.stream()
                .map(store -> new PriceOpportunityReport.Store(store.id(), store.number(), store.name())).toList();
        if (to == null) {
            return new Computed(null, null, purchasesFrom, 0, storeDtos, List.of());
        }
        LocalDate from = to.minusDays(days - 1L);
        BigDecimal months = BigDecimal.valueOf(days).divide(DAYS_IN_MONTH, MATH);

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            // Przyjęcia wszystkich sklepów (najdłuższe zapytanie raportu) nie zależą od kandydatów: od razu, równolegle
            // ze sprzedażą; rowsOf niżej dołącza do tego wczytywania.
            // Błąd wczytywania wyjdzie jeszcze raz w rowsOf, więc wynik tego zadania nie jest potrzebny.
            pool.submit(() -> purchasePrices.preload(storeId, userId, purchasesFrom, today));
            Future<List<SaleRepository.ArticleSales>> ourSales = pool.submit(() -> read(false,
                    () -> List.copyOf(sales.sumArticles(storeId, from, to))));
            Future<Map<String, BigDecimal>> promo = pool.submit(() -> read(true,
                    () -> sales.sumArticlePromotionSales(storeId, from, to, PromotionReportService.PRICE_FACTOR,
                            PromotionReportService.MIN_REFERENCE_DAYS).stream()
                            .collect(Collectors.toMap(SaleRepository.ArticlePromotionSales::getItm8,
                                    SaleRepository.ArticlePromotionSales::getQuantity, BigDecimal::add))));
            Map<UUID, Future<StoreSales>> otherSales = new LinkedHashMap<>();
            for (StoreSummary store : ordered) {
                if (!store.id().equals(storeId)) {
                    otherSales.put(store.id(), pool.submit(() -> read(false,
                            () -> StoreSales.of(sales.sumArticles(store.id(), from, to)))));
                }
            }
            Future<RequiredMargins> required = pool.submit(
                    () -> heavy.run(() -> readOnly.execute(status -> lowMargins.required(storeId))));
            Future<List<PriceRoundingRule>> roundingRules = pool.submit(() -> rounding.active(storeId));
            Future<Map<String, String>> names = pool.submit(() -> readOnly.execute(status -> nomenclatures
                    .findAllByStore(storeId).stream().collect(Collectors.toMap(Nomenclature::getCode,
                            nomenclature -> nomenclature.getName().replaceFirst("^\\d+[_ ]+", "").strip(),
                            (a, b) -> a))));

            Map<String, BigDecimal> promoQuantity = get(promo);
            List<SaleRepository.ArticleSales> ourRows = get(ourSales);
            BigDecimal ourGross = StoreSales.of(ourRows).gross();
            List<Sold> goods = new ArrayList<>();
            for (SaleRepository.ArticleSales row : ourRows) {
                String subfamily = row.getSubfamilyCode();
                if (subfamily == null || RegionGroups.isNotGoods(subfamily)
                        || SKIPPED_NOMENCLATURES.stream().anyMatch(subfamily::startsWith)
                        || row.getQuantity() == null || row.getQuantity().signum() <= 0
                        || row.getSaleValueGross() == null || row.getSaleValueGross().signum() <= 0) {
                    continue;
                }
                BigDecimal inPromo = promoQuantity.getOrDefault(row.getItm8(), BigDecimal.ZERO);
                BigDecimal regular = row.getQuantity().subtract(inPromo).max(BigDecimal.ZERO).min(row.getQuantity());
                goods.add(new Sold(row.getItm8(), subfamily, row.getName(), row.getEan(), row.getBrand(),
                        row.getQuantity(), row.getCostValue(), row.getSaleValueGross(), row.getSaleValueNet(),
                        regular));
            }
            goods.sort(Comparator.comparing(Sold::regular).reversed());
            Map<String, Integer> ranks = new HashMap<>();
            for (int i = 0; i < goods.size(); i++) {
                ranks.put(goods.get(i).itm8, i + 1);
            }
            BigDecimal minRegular = MIN_MONTHLY.multiply(months);
            List<Sold> eligible = goods.stream().filter(sold -> sold.regular.compareTo(minRegular) >= 0
                    && sold.regularShare().compareTo(MIN_REGULAR_SHARE) >= 0).toList();
            Map<String, Sold> candidates = new LinkedHashMap<>();
            eligible.stream().limit(STRONG_LIMIT).forEach(sold -> candidates.put(sold.itm8, sold));
            eligible.stream().sorted(Comparator.comparing(Sold::regularGross).reversed()).limit(STRONG_LIMIT)
                    .forEach(sold -> candidates.putIfAbsent(sold.itm8, sold));
            Set<String> strongItm8s = Set.copyOf(candidates.keySet());
            // Odwrotność: artykuł, któremu cena odebrała klientów, sprzedaje już mniej, więc szersza grupa.
            BigDecimal minLower = MIN_LOWER_MONTHLY.multiply(months);
            goods.stream().filter(sold -> sold.quantity.compareTo(minLower) >= 0)
                    .sorted(Comparator.comparing(Sold::regularGross).reversed()).limit(LOWER_LIMIT)
                    .forEach(sold -> candidates.putIfAbsent(sold.itm8, sold));

            LocalDate lastFullEnd = to.plusDays(1).withDayOfMonth(1);
            LocalDate historyFrom = lastFullEnd.minusMonths(HISTORY_MONTHS);
            String[] itm8s = candidates.keySet().toArray(String[]::new);
            Future<Map<String, List<SaleRepository.MonthSeries>>> series = pool.submit(() -> read(false,
                    () -> sales.findMonthSeries(storeId, itm8s, historyFrom, lastFullEnd).stream()
                            .collect(Collectors.groupingBy(SaleRepository.MonthSeries::getItm8, LinkedHashMap::new,
                                    Collectors.toList()))));
            Future<Map<String, ShelfPriceRepository.ShelfPrice>> shelf = pool.submit(() -> heavy.run(
                    () -> readOnly.execute(status -> shelfPrices.findShelfPrices(storeId, itm8s, today).stream()
                            .collect(Collectors.toMap(ShelfPriceRepository.ShelfPrice::getItm8, price -> price,
                                    (a, b) -> a)))));
            Future<PurchasePriceComparison> purchases = pool.submit(() -> purchasePrices.rowsOf(storeId, userId,
                    purchasesFrom, today, candidates.keySet()));

            Map<UUID, StoreSales> others = new HashMap<>();
            for (Map.Entry<UUID, Future<StoreSales>> entry : otherSales.entrySet()) {
                others.put(entry.getKey(), get(entry.getValue()));
            }
            Context context = new Context(storeId, months, get(required), get(roundingRules), get(names),
                    ranks, others, ourGross,
                    ordered.stream().collect(Collectors.toMap(StoreSummary::id, store -> store)));
            Map<String, List<SaleRepository.MonthSeries>> monthly = get(series);
            Map<String, ShelfPriceRepository.ShelfPrice> shelves = get(shelf);
            Map<String, PurchasePriceComparison.Row> purchaseRows = new HashMap<>();
            for (PurchasePriceComparison.Row row : get(purchases).rows()) {
                String itm8 = row.cells().getFirst().itm8();
                if (itm8 != null) {
                    purchaseRows.putIfAbsent(itm8, row);
                }
            }

            int strong = 0;
            List<Built> rows = new ArrayList<>();
            List<Built> lowered = new ArrayList<>();
            List<Built> oneOffs = new ArrayList<>();
            for (Sold sold : candidates.values()) {
                List<PriceOpportunityReport.Month> history = months(monthly.getOrDefault(sold.itm8, List.of()),
                        historyFrom, lastFullEnd);
                boolean isStrong = strongItm8s.contains(sold.itm8) && steady(history);
                if (isStrong) {
                    strong++;
                } else if (!soldLately(history)) {
                    continue;
                }
                Built built = build(context, sold, history, shelves.get(sold.itm8), purchaseRows.get(sold.itm8),
                        isStrong);
                if (built != null) {
                    PriceOpportunityReport.Row row = built.row;
                    (row.lower() != null ? lowered
                            : row.raise() == null && row.purchase() != null && row.purchase().oneOff() ? oneOffs
                                    : rows).add(built);
                }
            }
            Comparator<Built> byGain = Comparator.comparing((Built built) -> built.row.monthlyGain()).reversed();
            rows.sort(byGain);
            lowered.sort(byGain);
            oneOffs.sort(byGain);
            List<Built> result = new ArrayList<>(rows.subList(0, Math.min(rows.size(), ROW_LIMIT)));
            result.addAll(oneOffs.subList(0, Math.min(oneOffs.size(), ONE_OFF_ROW_LIMIT)));
            result.addAll(lowered.subList(0, Math.min(lowered.size(), LOWER_ROW_LIMIT)));
            return new Computed(from, to, purchasesFrom, strong, storeDtos, List.copyOf(result));
        }
    }

    private record Context(UUID storeId, BigDecimal months, RequiredMargins required, List<PriceRoundingRule> rounding,
            Map<String, String> names, Map<String, Integer> ranks, Map<UUID, StoreSales> otherSales,
            BigDecimal ourGross, Map<UUID, StoreSummary> stores) {
    }

    /** Sprzedaż sklepu w okresie: sztuki artykułów i obrót brutto całego sklepu (do popytu względem wielkości). */
    private record StoreSales(Map<String, BigDecimal> quantities, BigDecimal gross) {

        static StoreSales of(List<SaleRepository.ArticleSales> rows) {
            Map<String, BigDecimal> quantities = new HashMap<>();
            BigDecimal gross = BigDecimal.ZERO;
            for (SaleRepository.ArticleSales row : rows) {
                if (row.getQuantity() != null) {
                    quantities.merge(row.getItm8(), row.getQuantity(), BigDecimal::add);
                }
                if (row.getSaleValueGross() != null) {
                    gross = gross.add(row.getSaleValueGross());
                }
            }
            return new StoreSales(quantities, gross);
        }
    }

    /** Sprzedaż w każdym z {@link #STEADY_MONTHS} ostatnich pełnych miesięcy (artykuł dalej jest w sprzedaży). */
    private static boolean soldLately(List<PriceOpportunityReport.Month> history) {
        return history.size() >= STEADY_MONTHS && history.subList(history.size() - STEADY_MONTHS, history.size())
                .stream().allMatch(month -> month.quantity().signum() > 0);
    }

    /** Wszystkie miesiące historii po kolei, miesiąc bez sprzedaży z ilością 0. */
    private static List<PriceOpportunityReport.Month> months(List<SaleRepository.MonthSeries> rows, LocalDate from,
            LocalDate end) {
        Map<LocalDate, SaleRepository.MonthSeries> byMonth = rows.stream()
                .collect(Collectors.toMap(SaleRepository.MonthSeries::getMonth, row -> row, (a, b) -> a));
        List<PriceOpportunityReport.Month> result = new ArrayList<>();
        for (LocalDate month = from; month.isBefore(end); month = month.plusMonths(1)) {
            SaleRepository.MonthSeries row = byMonth.get(month);
            BigDecimal price = row == null || row.getPrice() == null
                    || row.getSaleDays() == null || row.getSaleDays() < HISTORY_MIN_DAYS ? null
                            : BigDecimal.valueOf(row.getPrice()).setScale(2, RoundingMode.HALF_UP);
            result.add(new PriceOpportunityReport.Month(month,
                    row == null ? BigDecimal.ZERO : row.getQuantity().setScale(1, RoundingMode.HALF_UP), price));
        }
        return result;
    }

    /** Ostatnie {@link #STEADY_MONTHS} pełne miesiące ze sprzedażą, najsłabszy nie poniżej 40% ich średniej. */
    static boolean steady(List<PriceOpportunityReport.Month> history) {
        if (history.size() < STEADY_MONTHS) {
            return false;
        }
        List<BigDecimal> last = history.subList(history.size() - STEADY_MONTHS, history.size()).stream()
                .map(PriceOpportunityReport.Month::quantity).toList();
        if (last.stream().anyMatch(quantity -> quantity.signum() <= 0)) {
            return false;
        }
        BigDecimal average = last.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(STEADY_MONTHS), MATH);
        return last.stream().allMatch(quantity -> quantity.compareTo(average.multiply(STEADY_FLOOR)) >= 0);
    }

    private Built build(Context context, Sold sold, List<PriceOpportunityReport.Month> history,
            ShelfPriceRepository.ShelfPrice shelf, PurchasePriceComparison.Row purchaseRow, boolean strong) {
        BigDecimal perMonth = sold.quantity.divide(context.months, MATH);
        BigDecimal regularPerMonth = sold.regular.divide(context.months, MATH);
        BigDecimal netRatio = sold.net != null && sold.net.signum() > 0 ? sold.net.divide(sold.gross, MATH) : null;
        BigDecimal vat = netRatio == null ? null : vat(netRatio);

        Bought ours = purchaseRow == null ? null : latest(purchaseRow.cells().getFirst());
        BigDecimal unitCost = ours != null ? ours.price
                : sold.cost != null && sold.cost.signum() > 0 ? sold.cost.divide(sold.quantity, MATH) : null;
        BigDecimal periodMargin = sold.net != null && sold.cost != null
                ? sold.net.subtract(sold.cost).multiply(HUNDRED).divide(sold.gross, 1, RoundingMode.HALF_UP)
                : null;

        PriceOpportunityReport.Strength strength = new PriceOpportunityReport.Strength(
                perMonth.setScale(1, RoundingMode.HALF_UP),
                sold.gross.divide(context.months, 2, RoundingMode.HALF_UP), sold.regularShare(),
                context.ranks.getOrDefault(sold.itm8, 0), steadyMonths(history), trend(history), periodMargin);
        PriceOpportunityReport.PriceChange change = priceChange(history);
        List<PriceOpportunityReport.StorePrice> storePrices = storePrices(context, purchaseRow);
        PriceOpportunityReport.Raise raise = !strong || shelf == null || vat == null ? null
                : raise(context, sold, shelf, storePrices, ours, unitCost, vat, netRatio, regularPerMonth, change);
        PriceOpportunityReport.Purchase purchase = !strong || purchaseRow == null || ours == null ? null
                : purchase(context, purchaseRow, ours, perMonth);
        // Odwrotność: cena odebrała klientów. Tylko gdy nie ma okazji, bo podwyżka i obniżka naraz się wykluczają.
        PriceOpportunityReport.Lower lower = raise != null || (purchase != null && !purchase.oneOff()) || shelf == null
                || vat == null
                || unitCost == null ? null
                        : lower(context, sold, shelf, storePrices, unitCost, netRatio, vat, regularPerMonth, change);
        if (raise == null && purchase == null && lower == null) {
            return null;
        }
        // Jednorazowa okazja zakupu nie wchodzi do zysku okazji (nie da się jej powtarzać), chyba że jest jedyna.
        BigDecimal purchaseGain = purchase == null || (purchase.oneOff() && raise != null) ? BigDecimal.ZERO
                : purchase.monthlyGain();
        BigDecimal gain = lower != null ? lower.monthlyGain()
                : (raise == null ? BigDecimal.ZERO : raise.monthlyGain()).add(purchaseGain);
        PriceOpportunityReport.Row row = new PriceOpportunityReport.Row(sold.itm8,
                sold.ean == null ? null : sold.ean.strip().replaceFirst("^0+(?=\\d)", ""), sold.name, sold.brand,
                sold.subfamily, strength, raise, purchase, lower, gain.setScale(2, RoundingMode.HALF_UP), history,
                null, link(context, sold, purchaseRow));
        String facts = facts(context, row);
        return new Built(row, facts, hash(facts));
    }

    /** Stawka VAT z proporcji sprzedaży netto do brutto, do najbliższej stawki. */
    private static BigDecimal vat(BigDecimal netRatio) {
        BigDecimal rate = BigDecimal.ONE.divide(netRatio, MATH).subtract(BigDecimal.ONE).multiply(HUNDRED);
        return VAT_RATES.stream().min(Comparator.comparing(candidate -> candidate.subtract(rate).abs())).orElseThrow();
    }

    private static int steadyMonths(List<PriceOpportunityReport.Month> history) {
        int count = 0;
        for (int i = history.size() - 1; i >= 0 && count < 6 && history.get(i).quantity().signum() > 0; i--) {
            count++;
        }
        return count;
    }

    /** % zmiany sprzedaży 3 ostatnich miesięcy wobec 3 wcześniejszych, do 5 punktów. */
    static BigDecimal trend(List<PriceOpportunityReport.Month> history) {
        if (history.size() < 6) {
            return null;
        }
        BigDecimal recent = sum(history.subList(history.size() - 3, history.size()));
        BigDecimal before = sum(history.subList(history.size() - 6, history.size() - 3));
        if (before.signum() <= 0) {
            return null;
        }
        BigDecimal percent = recent.subtract(before).multiply(HUNDRED).divide(before, MATH);
        return percent.divide(BigDecimal.valueOf(5), 0, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(5));
    }

    private static BigDecimal sum(List<PriceOpportunityReport.Month> months) {
        return months.stream().map(PriceOpportunityReport.Month::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * Ostatnia trwała podwyżka: typowa cena miesiąca wyższa o 3% od dwóch poprzednich i nie niższa o więcej niż 2%
     * w następnym (podwyżka, a nie koniec promocji), z co najmniej dwoma miesiącami po niej. Sprzedaż to średnia do
     * 3 miesięcy przed i po.
     */
    static PriceOpportunityReport.PriceChange priceChange(List<PriceOpportunityReport.Month> history) {
        PriceOpportunityReport.PriceChange found = null;
        for (int i = 1; i + 1 < history.size(); i++) {
            BigDecimal price = history.get(i).price();
            BigDecimal next = history.get(i + 1).price();
            BigDecimal previous = history.get(i - 1).price();
            BigDecimal earlier = i >= 2 ? history.get(i - 2).price() : null;
            if (price == null || previous == null || next == null) {
                continue;
            }
            BigDecimal before = earlier == null ? previous : previous.max(earlier);
            if (price.compareTo(before.multiply(HISTORY_STEP)) < 0
                    || next.compareTo(price.multiply(HISTORY_KEPT)) < 0) {
                continue;
            }
            BigDecimal quantityBefore = average(history.subList(Math.max(0, i - 3), i));
            BigDecimal quantityAfter = average(history.subList(i, Math.min(history.size(), i + 3)));
            if (quantityBefore.signum() <= 0) {
                continue;
            }
            BigDecimal ratio = quantityAfter.divide(quantityBefore, MATH);
            if (ratio.compareTo(HELD) < 0 && ratio.compareTo(DROPPED) >= 0) {
                found = null;
                continue;
            }
            found = new PriceOpportunityReport.PriceChange(history.get(i).month(), previous, price,
                    quantityBefore.setScale(0, RoundingMode.HALF_UP), quantityAfter.setScale(0, RoundingMode.HALF_UP),
                    ratio.compareTo(HELD) >= 0);
        }
        return found;
    }

    private static BigDecimal average(List<PriceOpportunityReport.Month> months) {
        return months.isEmpty() ? BigDecimal.ZERO : sum(months).divide(BigDecimal.valueOf(months.size()), MATH);
    }

    /**
     * Zwykłe ceny towaru w innych sklepach za naszą sztukę, ich sprzedaż na miesiąc i popyt względem wielkości sklepu
     * (sztuki na 1000 zł obrotu całego sklepu w okresie).
     */
    private static List<PriceOpportunityReport.StorePrice> storePrices(Context context,
            PurchasePriceComparison.Row purchaseRow) {
        List<PriceOpportunityReport.StorePrice> storePrices = new ArrayList<>();
        if (purchaseRow == null || purchaseRow.packSuspect()) {
            return storePrices;
        }
        for (PurchasePriceComparison.Cell cell : purchaseRow.cells().subList(1, purchaseRow.cells().size())) {
            if (cell.salePrice() == null || cell.salePrice().signum() <= 0 || cell.itm8() == null) {
                continue;
            }
            BigDecimal factor = cell.packFactor() == null || cell.packFactor().signum() <= 0 ? BigDecimal.ONE
                    : cell.packFactor();
            StoreSales theirs = context.otherSales.get(cell.storeId());
            BigDecimal theirQuantity = theirs == null ? BigDecimal.ZERO
                    : theirs.quantities.getOrDefault(cell.itm8(), BigDecimal.ZERO).multiply(factor);
            StoreSummary store = context.stores.get(cell.storeId());
            storePrices.add(new PriceOpportunityReport.StorePrice(cell.storeId(), store.number(), store.name(),
                    cell.salePrice().divide(factor, 2, RoundingMode.HALF_UP),
                    theirQuantity.divide(context.months, 1, RoundingMode.HALF_UP),
                    demand(theirQuantity, theirs == null ? null : theirs.gross)));
        }
        return storePrices;
    }

    /**
     * Artykuł do okna łączenia: połączony ręcznie, gdy któryś sklep wiersza zakupów ma połączenie, a brakujący, gdy
     * któryś inny sklep nie ma w wierszu swojego artykułu (np. lokalny kod 99… w każdym sklepie inny).
     */
    private static ArticleLinkSource link(Context context, Sold sold, PurchasePriceComparison.Row purchaseRow) {
        if (context.stores.size() < 2) {
            return null;
        }
        boolean linked = purchaseRow != null
                && purchaseRow.cells().stream().anyMatch(cell -> cell.linkId() != null);
        boolean missing = purchaseRow == null || purchaseRow.cells().size() < context.stores.size()
                || purchaseRow.cells().stream().anyMatch(cell -> cell.itm8() == null);
        return new ArticleLinkSource(context.storeId, sold.itm8, linked, missing);
    }

    /** Sztuki na 1000 zł obrotu sklepu; {@code null} bez obrotu. */
    private static BigDecimal demand(BigDecimal quantity, BigDecimal storeGross) {
        return storeGross == null || storeGross.signum() <= 0 ? null
                : quantity.multiply(BigDecimal.valueOf(1000)).divide(storeGross, 4, RoundingMode.HALF_UP);
    }

    private PriceOpportunityReport.Raise raise(Context context, Sold sold, ShelfPriceRepository.ShelfPrice shelf,
            List<PriceOpportunityReport.StorePrice> storePrices, Bought ours, BigDecimal unitCost, BigDecimal vat,
            BigDecimal netRatio, BigDecimal regularPerMonth, PriceOpportunityReport.PriceChange change) {
        BigDecimal price = shelf.getRegularPrice();
        if (price == null || price.signum() <= 0 || (change != null && !change.held())) {
            return null;
        }
        List<PriceOpportunityReport.StorePrice> higher = storePrices.stream()
                .filter(other -> other.quantityPerMonth().signum() > 0
                        && other.price().compareTo(price.multiply(MARKET_STEP)) >= 0
                        && other.price().subtract(price).compareTo(MARKET_MIN_DIFFERENCE) >= 0)
                .toList();
        boolean cheaperElsewhere = storePrices.stream()
                .anyMatch(other -> other.price().multiply(MARKET_STEP).compareTo(price) <= 0);
        BigDecimal currentMargin = unitCost == null ? null : Margin.percent(price, vat, unitCost, 1);
        String supplier = ours == null ? null : ours.supplierCode();
        BigDecimal requiredMargin = context.required.of(supplier, sold.subfamily);
        boolean market = !higher.isEmpty();
        boolean held = change != null && change.held();
        boolean lowMargin = currentMargin != null && requiredMargin != null
                && currentMargin.compareTo(requiredMargin.subtract(BigDecimal.ONE)) < 0;
        // Gdy inne sklepy sprzedają taniej, sama marża nie wystarcza: podwyżka zrobiłaby z nas najdroższy sklep.
        if (!market && !held && (!lowMargin || cheaperElsewhere)) {
            return null;
        }
        List<Evidence> evidence = new ArrayList<>();
        BigDecimal target;
        if (market) {
            evidence.add(Evidence.MARKET);
            BigDecimal lowestHigher = higher.stream().map(PriceOpportunityReport.StorePrice::price)
                    .min(Comparator.naturalOrder()).orElseThrow();
            BigDecimal cap = price.multiply(MAX_MARKET_RAISE);
            target = lowestHigher.compareTo(cap) <= 0 ? lowestHigher : retail(context, cap.setScale(2,
                    RoundingMode.DOWN));
        } else if (held) {
            target = retail(context, price.multiply(HISTORY_RAISE).setScale(2, RoundingMode.HALF_UP));
        } else {
            BigDecimal needed = Margin.salePrice(unitCost, vat, requiredMargin, 2, RoundingMode.UP);
            BigDecimal cap = price.multiply(MAX_MARGIN_RAISE).setScale(2, RoundingMode.DOWN);
            target = retail(context, needed == null ? cap : needed.min(cap));
        }
        if (held) {
            evidence.add(Evidence.HISTORY);
        }
        if (lowMargin) {
            evidence.add(Evidence.LOW_MARGIN);
        }
        if (target.subtract(price).compareTo(new BigDecimal("0.05")) < 0) {
            return null;
        }
        BigDecimal gain = regularPerMonth.multiply(target.subtract(price)).multiply(netRatio)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal half = regularPerMonth.multiply(new BigDecimal("0.5"));
        PriceOpportunityConfidence confidence = market && (held
                || higher.stream().anyMatch(other -> other.quantityPerMonth().compareTo(half) >= 0))
                        ? PriceOpportunityConfidence.HIGH
                        : market || held ? PriceOpportunityConfidence.MEDIUM : PriceOpportunityConfidence.LOW;
        return new PriceOpportunityReport.Raise(price, target, currentMargin,
                unitCost == null ? null : Margin.percent(target, vat, unitCost, 1), requiredMargin, gain,
                List.copyOf(evidence), confidence, List.copyOf(storePrices), change);
    }

    /**
     * Odwrotność okazji: cena odebrała klientów. Dowody: nasza ostatnia trwała podwyżka, po której sprzedaż spadła
     * poniżej 85% i cena dalej jest po podwyżce ({@link Evidence#LOST_SALES}), albo inny sklep sprzedaje ten towar
     * taniej o 3% i 10 gr, a względem swojej wielkości sprzedaje co najmniej 1,3 raza więcej
     * ({@link Evidence#CHEAPER_SELLS_MORE}). Proponowana cena: najwyższa z cen takich sklepów, a bez nich cena sprzed
     * podwyżki. Szacunek sprzedaży: sprzedaż sprzed podwyżki, a bez niej nasza × przewaga popytu innego sklepu (do 1,5).
     * Zysk to marża po obniżce przy szacowanej sprzedaży minus marża dziś, może być ujemny (obniżka się nie zwróci).
     */
    private PriceOpportunityReport.Lower lower(Context context, Sold sold, ShelfPriceRepository.ShelfPrice shelf,
            List<PriceOpportunityReport.StorePrice> storePrices, BigDecimal unitCost, BigDecimal netRatio,
            BigDecimal vat, BigDecimal regularPerMonth, PriceOpportunityReport.PriceChange change) {
        BigDecimal price = shelf.getRegularPrice();
        if (price == null || price.signum() <= 0) {
            return null;
        }
        boolean lost = change != null && !change.held()
                && price.compareTo(change.priceAfter().multiply(STILL_RAISED)) >= 0
                && change.quantityBefore().compareTo(MIN_MONTHLY) >= 0;
        BigDecimal ourDemand = demand(sold.quantity, context.ourGross);
        List<PriceOpportunityReport.StorePrice> cheaper = ourDemand == null || ourDemand.signum() <= 0 ? List.of()
                : storePrices.stream()
                        .filter(other -> other.demand() != null
                                && other.price().multiply(MARKET_STEP).compareTo(price) <= 0
                                && price.subtract(other.price()).compareTo(MARKET_MIN_DIFFERENCE) >= 0
                                && other.quantityPerMonth().compareTo(MIN_MONTHLY) >= 0
                                && other.demand().compareTo(ourDemand.multiply(MORE_DEMAND)) >= 0)
                        .toList();
        if (!lost && cheaper.isEmpty()) {
            return null;
        }
        BigDecimal target = !cheaper.isEmpty()
                ? cheaper.stream().map(PriceOpportunityReport.StorePrice::price).max(Comparator.naturalOrder())
                        .orElseThrow()
                : retail(context, change.priceBefore());
        if (price.subtract(target).compareTo(new BigDecimal("0.05")) < 0) {
            return null;
        }
        BigDecimal newUnitMargin = target.multiply(netRatio).subtract(unitCost);
        if (newUnitMargin.signum() <= 0) {
            return null;
        }
        BigDecimal recovery = cheaper.stream().map(other -> other.demand().divide(ourDemand, MATH))
                .max(Comparator.naturalOrder()).orElse(BigDecimal.ONE).min(MAX_RECOVERY);
        BigDecimal expected = lost
                ? change.quantityBefore().multiply(sold.regularShare()).divide(HUNDRED, MATH)
                : regularPerMonth.multiply(recovery);
        BigDecimal gain = expected.multiply(newUnitMargin)
                .subtract(regularPerMonth.multiply(price.multiply(netRatio).subtract(unitCost)))
                .setScale(2, RoundingMode.HALF_UP);
        List<Evidence> evidence = new ArrayList<>();
        if (lost) {
            evidence.add(Evidence.LOST_SALES);
        }
        if (!cheaper.isEmpty()) {
            evidence.add(Evidence.CHEAPER_SELLS_MORE);
        }
        PriceOpportunityConfidence confidence = lost && !cheaper.isEmpty() ? PriceOpportunityConfidence.HIGH
                : lost || recovery.compareTo(MAX_RECOVERY) >= 0 ? PriceOpportunityConfidence.MEDIUM
                        : PriceOpportunityConfidence.LOW;
        return new PriceOpportunityReport.Lower(price, target, regularPerMonth.setScale(1, RoundingMode.HALF_UP),
                expected.setScale(1, RoundingMode.HALF_UP), Margin.percent(price, vat, unitCost, 1),
                Margin.percent(target, vat, unitCost, 1), gain, ourDemand, List.copyOf(evidence), confidence,
                List.copyOf(storePrices), change);
    }

    /** Cena z końcówką: przedziały zaokrąglania sklepu, a poza nimi w górę do ,x9. */
    private static BigDecimal retail(Context context, BigDecimal price) {
        BigDecimal rounded = PriceRoundingService.round(context.rounding, price);
        if (rounded.compareTo(price) != 0) {
            return rounded;
        }
        return price.add(GROSZ).divide(TEN_GROSZY, 0, RoundingMode.CEILING).multiply(TEN_GROSZY).subtract(GROSZ);
    }

    /**
     * Dostawa z wiersza „Artykułów w sklepach”: cena za naszą sztukę i rodzaj jednorazowej okazji ({@code null} =
     * zwykła dostawa). Jednorazowa, jak przy przyjęciu dostawy przy cenie dużo niższej niż zwykle: cena nietypowa
     * (3 razy niższa od mediany sklepu, {@code OUTLIER}), cena niższa o ponad 15% od mediany pozostałych dostaw tego
     * sklepu ({@code PRICE}, od 2 dostaw) albo partia ponad 5 razy większa niż zwykle ({@code QUANTITY}, od 3 dostaw;
     * zwykle krótki termin). Takiej ceny nie da się powtarzać, więc okazja z niej idzie do osobnej kategorii.
     */
    private record Bought(UUID storeId, boolean ourStore, PurchasePriceComparison.Delivery delivery, BigDecimal price,
            PriceOpportunityReport.OneOff oneOff) {

        LocalDate date() {
            return delivery.date();
        }

        String supplierCode() {
            return delivery.supplierCode();
        }

        String supplierName() {
            return delivery.supplierName();
        }
    }

    /** Dostawy komórki sklepu z oceną, czy były jednorazowe. */
    private static List<Bought> bought(PurchasePriceComparison.Cell cell, boolean ourStore) {
        record Raw(PurchasePriceComparison.Delivery delivery, BigDecimal price, boolean outlier) {
        }
        List<Raw> all = new ArrayList<>();
        for (PurchasePriceComparison.Price price : cell.prices()) {
            for (PurchasePriceComparison.Delivery delivery : price.deliveries()) {
                all.add(new Raw(delivery, price.price(), price.outlier()));
            }
        }
        List<Bought> result = new ArrayList<>();
        for (Raw one : all) {
            List<Raw> others = all.stream().filter(other -> other != one && !other.outlier).toList();
            BigDecimal priceMedian = others.size() >= 2 ? PurchasePriceComparisonService.median(
                    others.stream().map(Raw::price).sorted().toList()) : null;
            BigDecimal quantityMedian = others.size() >= 3 ? PurchasePriceComparisonService.median(
                    others.stream().map(other -> other.delivery.quantity()).sorted().toList()) : null;
            PriceOpportunityReport.OneOff oneOff = one.outlier ? PriceOpportunityReport.OneOff.OUTLIER
                    : priceMedian != null && one.price.compareTo(priceMedian.multiply(ONE_OFF_PRICE)) < 0
                            ? PriceOpportunityReport.OneOff.PRICE
                            : quantityMedian != null && quantityMedian.signum() > 0 && one.delivery.quantity()
                                    .compareTo(quantityMedian.multiply(ONE_OFF_QUANTITY)) > 0
                                            ? PriceOpportunityReport.OneOff.QUANTITY
                                            : null;
            result.add(new Bought(cell.storeId(), ourStore, one.delivery, one.price, oneOff));
        }
        return result;
    }

    /** Nasza ostatnia zwykła dostawa (bez jednorazowych); {@code null} bez takiej. */
    private static Bought latest(PurchasePriceComparison.Cell cell) {
        return bought(cell, true).stream().filter(one -> one.oneOff == null)
                .max(Comparator.comparing(Bought::date)).orElse(null);
    }

    private static String supplierKey(String code, String name) {
        String plain = code == null ? "" : code.strip().replaceFirst("^0+(?=\\d)", "");
        return !plain.isEmpty() ? plain : "N|" + Objects.requireNonNullElse(name, "").strip().toUpperCase(Locale.ROOT);
    }

    private static boolean base(String code) {
        return code != null && BASE_SUPPLIERS.contains(code.strip().replaceFirst("^0+(?=\\d)", ""));
    }

    private static PriceOpportunityReport.PurchaseDelivery dto(Context context, Bought bought) {
        StoreSummary store = context.stores.get(bought.storeId);
        PurchasePriceComparison.Delivery delivery = bought.delivery;
        return new PriceOpportunityReport.PurchaseDelivery(bought.storeId, store.number(), store.name(),
                bought.ourStore, delivery.documentId(), delivery.number(), delivery.date(), delivery.supplierCode(),
                delivery.supplierName(), delivery.quantity(), delivery.packFactor(),
                bought.price.setScale(2, RoundingMode.HALF_UP), delivery.invoiceId(), delivery.invoiceNumber(),
                bought.oneOff);
    }

    /**
     * Tańszy zakup: ostatnia dostawa każdego dostawcy w każdym sklepie (u nas tylko od innych dostawców) wobec naszej
     * ostatniej zwykłej dostawy. Najpierw najtańsza zwykła oferta; gdy taniej było tylko jednorazowo, okazja ma
     * {@code oneOff} (osobna kategoria, niska pewność). Do tego ostatnie dostawy wszystkich sklepów do porównania.
     */
    private PriceOpportunityReport.Purchase purchase(Context context, PurchasePriceComparison.Row row, Bought ours,
            BigDecimal perMonth) {
        if (row.packSuspect()) {
            return null;
        }
        String ourSupplier = supplierKey(ours.supplierCode(), ours.supplierName());
        LocalDate oldest = ours.date().minusDays(OFFER_MAX_AGE_DAYS);
        Bought regular = null;
        Bought oneOff = null;
        List<Bought> everything = new ArrayList<>();
        for (int i = 0; i < row.cells().size(); i++) {
            List<Bought> cell = bought(row.cells().get(i), i == 0);
            everything.addAll(cell);
            Map<String, Bought> bySupplier = new HashMap<>();
            for (Bought one : cell) {
                bySupplier.merge(supplierKey(one.supplierCode(), one.supplierName()), one,
                        (a, b) -> b.date().isAfter(a.date()) ? b : a);
            }
            for (Map.Entry<String, Bought> entry : bySupplier.entrySet()) {
                Bought offer = entry.getValue();
                boolean sameSupplier = entry.getKey().equals(ourSupplier);
                if ((i == 0 && sameSupplier) || offer.date().isBefore(oldest)
                        || offer.price.compareTo(ours.price.multiply(CHEAPER)) > 0
                        || ours.price.subtract(offer.price).compareTo(MIN_SAVING) < 0
                        || (base(offer.supplierCode()) && base(ours.supplierCode()))) {
                    continue;
                }
                if (offer.oneOff == null) {
                    if (regular == null || offer.price.compareTo(regular.price) < 0) {
                        regular = offer;
                    }
                } else if (oneOff == null || offer.price.compareTo(oneOff.price) < 0) {
                    oneOff = offer;
                }
            }
        }
        Bought best = regular != null ? regular : oneOff;
        if (best == null) {
            return null;
        }
        boolean sameSupplier = supplierKey(best.supplierCode(), best.supplierName()).equals(ourSupplier);
        BigDecimal saving = ours.price.subtract(best.price);
        boolean large = saving.multiply(HUNDRED).compareTo(ours.price.multiply(BigDecimal.TEN)) >= 0;
        PriceOpportunityConfidence confidence = regular == null ? PriceOpportunityConfidence.LOW
                : !sameSupplier && large && !best.date().isBefore(ours.date()) ? PriceOpportunityConfidence.HIGH
                        : PriceOpportunityConfidence.MEDIUM;
        Set<UUID> shown = new LinkedHashSet<>();
        List<PriceOpportunityReport.PurchaseDelivery> recent = new ArrayList<>();
        for (Bought one : List.of(ours, best)) {
            shown.add(one.delivery.documentId());
        }
        recent.add(dto(context, ours));
        recent.add(dto(context, best));
        everything.stream().sorted(Comparator.comparing(Bought::date).reversed())
                .filter(one -> shown.add(one.delivery.documentId()))
                .limit(RECENT_DELIVERIES - 2L)
                .forEach(one -> recent.add(dto(context, one)));
        recent.sort(Comparator.comparing(PriceOpportunityReport.PurchaseDelivery::date).reversed());
        return new PriceOpportunityReport.Purchase(dto(context, ours), dto(context, best), sameSupplier,
                perMonth.multiply(saving).setScale(2, RoundingMode.HALF_UP), confidence, regular == null,
                List.copyOf(recent));
    }

    // --- fakty dla modelu ---

    /**
     * Fakty wiersza w jednej linii, z ilościami zaokrąglonymi do dwóch cyfr i miejscem w przedziale, żeby codzienne
     * drobne zmiany sprzedaży nie zmieniały skrótu (i nie wołały modelu od nowa).
     */
    private static String facts(Context context, PriceOpportunityReport.Row row) {
        List<String> parts = new ArrayList<>();
        String sub = row.nomenclature();
        String region = sub != null && sub.length() >= 2 ? context.names.get(sub.substring(0, 2)) : null;
        String subfamily = sub == null ? null : context.names.get(sub);
        parts.add(row.name() + (row.brand() == null || row.brand().isBlank() ? "" : " (marka " + row.brand() + ")")
                + (subfamily == null ? "" : ", " + subfamily.toLowerCase(Locale.ROOT))
                + (region == null ? "" : ", dział " + region.toLowerCase(Locale.ROOT)));
        PriceOpportunityReport.Strength strength = row.strength();
        parts.add("sprzedaż " + round2(strength.quantityPerMonth()) + " szt./mies., w " + top(strength.rank())
                + " sklepu, " + strength.regularShare().setScale(0, RoundingMode.HALF_UP) + "% poza promocją"
                + (strength.trend() == null ? "" : ", trend " + signed(strength.trend()) + "%"));
        PriceOpportunityReport.Raise raise = row.raise();
        if (raise != null) {
            parts.add("PODWYŻKA " + money(raise.price()) + " → " + money(raise.suggestedPrice()) + " zł"
                    + (raise.marginNow() == null ? ""
                            : ", marża " + percent(raise.marginNow()) + " → " + percent(raise.marginAfter()))
                    + (raise.requiredMargin() == null ? "" : " (wymagana " + percent(raise.requiredMargin()) + ")"));
            if (!raise.stores().isEmpty()) {
                parts.add("inne sklepy: " + raise.stores().stream()
                        .map(store -> money(store.price()) + " zł, " + round2(store.quantityPerMonth())
                                + " szt./mies.")
                        .collect(Collectors.joining("; ")));
            }
            PriceOpportunityReport.PriceChange change = raise.history();
            if (change != null) {
                parts.add("nasza podwyżka " + MONTH.format(change.month()) + ": " + money(change.priceBefore()) + " → "
                        + money(change.priceAfter()) + " zł, sprzedaż " + round2(change.quantityBefore()) + " → "
                        + round2(change.quantityAfter()) + " szt./mies.");
            }
        }
        PriceOpportunityReport.Lower lower = row.lower();
        if (lower != null) {
            parts.add("OBNIŻKA (cena odstrasza klientów) " + money(lower.price()) + " → " + money(lower.suggestedPrice())
                    + " zł, sprzedaż bez promocji " + round2(lower.quantityNow()) + " → szacunek "
                    + round2(lower.quantityExpected()) + " szt./mies., marża " + percent(lower.marginNow()) + " → "
                    + percent(lower.marginAfter()) + ", marża zł na miesiąc " + (lower.monthlyGain().signum() >= 0
                            ? "wzrośnie" : "spadnie"));
            if (!lower.stores().isEmpty()) {
                parts.add("inne sklepy: " + lower.stores().stream()
                        .map(store -> money(store.price()) + " zł, " + round2(store.quantityPerMonth())
                                + " szt./mies." + (store.demand() == null ? ""
                                        : ", " + round2(store.demand()) + " szt. na 1000 zł obrotu sklepu"))
                        .collect(Collectors.joining("; ")) + "; u nas " + round2(lower.ourDemand())
                        + " szt. na 1000 zł obrotu");
            }
            PriceOpportunityReport.PriceChange change = lower.history();
            if (change != null) {
                parts.add("nasza podwyżka " + MONTH.format(change.month()) + ": " + money(change.priceBefore()) + " → "
                        + money(change.priceAfter()) + " zł, sprzedaż " + round2(change.quantityBefore()) + " → "
                        + round2(change.quantityAfter()) + " szt./mies.");
            }
        }
        PriceOpportunityReport.Purchase purchase = row.purchase();
        if (purchase != null) {
            PriceOpportunityReport.PurchaseDelivery ours = purchase.ours();
            PriceOpportunityReport.PurchaseDelivery offer = purchase.offer();
            parts.add("ZAKUP nasz ostatni " + money(ours.price()) + " zł netto (" + supplier(ours.supplierName(),
                    ours.supplierCode()) + ", " + DAY.format(ours.date()) + ", " + round2(ours.quantity()) + " szt.) → "
                    + (offer.ourStore() ? "u nas od innego dostawcy" : "inny nasz sklep") + " " + money(offer.price())
                    + " zł (" + supplier(offer.supplierName(), offer.supplierCode()) + ", " + DAY.format(offer.date())
                    + ", " + round2(offer.quantity()) + " szt." + (purchase.sameSupplier() ? ", ten sam dostawca" : "")
                    + ")" + (offer.oneOff() == null ? ""
                            : switch (offer.oneOff()) {
                                case OUTLIER -> " JEDNORAZOWO: cena nietypowo niska (gratis, błąd albo krótki termin)";
                                case PRICE -> " JEDNORAZOWO: o wiele taniej niż zwykle w tamtym sklepie";
                                case QUANTITY -> " JEDNORAZOWO: nietypowo duża partia (zwykle krótki termin)";
                            }));
        }
        return String.join(" · ", parts);
    }

    /** Miejsce w przedziale: „pierwsza 50”, żeby przesunięcie o kilka miejsc nie zmieniało faktów. */
    private static String top(int rank) {
        for (int limit : new int[] {10, 25, 50, 100, 200, 400, 800}) {
            if (rank <= limit) {
                return "pierwszej " + limit;
            }
        }
        return "poza pierwszą 800";
    }

    private static String round2(BigDecimal value) {
        if (value == null || value.signum() == 0) {
            return "0";
        }
        return value.round(new MathContext(2, RoundingMode.HALF_UP)).stripTrailingZeros().toPlainString()
                .replace('.', ',');
    }

    private static String money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
    }

    private static String percent(BigDecimal value) {
        return value == null ? "?" : value.setScale(1, RoundingMode.HALF_UP).toPlainString().replace('.', ',') + "%";
    }

    private static String signed(BigDecimal value) {
        String text = value.stripTrailingZeros().toPlainString();
        return value.signum() > 0 ? "+" + text : text;
    }

    private static String supplier(String name, String code) {
        String text = Objects.requireNonNullElse(name, "").strip();
        return text.isEmpty() ? "dostawca " + Objects.requireNonNullElse(code, "?") : text;
    }

    static String hash(String facts) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((FACTS_VERSION + "|" + facts).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // --- zapytania ---

    /**
     * Zapytanie raportu we własnej transakcji tylko do odczytu, jak w gorszej marży, w limicie ciężkich zapytań
     * ({@link HeavyQueries}: raport nie zabiera całej puli połączeń innym żądaniom).
     */
    private <T> T read(boolean avoidMergeJoin, Supplier<T> query) {
        return heavy.run(() -> readOnly.execute(status -> {
            sales.tuneForReport();
            if (avoidMergeJoin) {
                sales.avoidMergeJoin();
            }
            return query.get();
        }));
    }

    private static <T> T get(Future<T> future) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(e.getCause());
        }
    }
}
