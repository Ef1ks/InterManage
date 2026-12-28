package com.intermanage.backend.sales.service;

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
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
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
import com.intermanage.backend.common.component.HeavyQueries;
import com.intermanage.backend.common.component.Percent;
import com.intermanage.backend.common.component.ReportPeriod;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.nomenclature.entity.Nomenclature;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.product.dto.ArticleLinkSource;
import com.intermanage.backend.product.dto.ArticleLinks;
import com.intermanage.backend.product.dto.ArticleLinksChanged;
import com.intermanage.backend.product.service.ArticleStoreLinkService;
import com.intermanage.backend.promotion.service.PromotionReportService;
import com.intermanage.backend.sales.component.DepartmentGrowthModel;
import com.intermanage.backend.sales.component.JoinedSales;
import com.intermanage.backend.sales.component.RegionGroups;
import com.intermanage.backend.sales.dto.CounterReport;
import com.intermanage.backend.sales.dto.DepartmentGrowthReport;
import com.intermanage.backend.sales.dto.DepartmentGrowthReport.Article;
import com.intermanage.backend.sales.dto.DepartmentGrowthReport.ArticleStore;
import com.intermanage.backend.sales.dto.DepartmentGrowthReport.Candidate;
import com.intermanage.backend.sales.dto.DepartmentGrowthReport.Cause;
import com.intermanage.backend.sales.dto.DepartmentGrowthReport.CauseKind;
import com.intermanage.backend.sales.dto.DepartmentGrowthReport.Department;
import com.intermanage.backend.sales.dto.DepartmentGrowthReport.Family;
import com.intermanage.backend.sales.dto.DepartmentGrowthReport.Presence;
import com.intermanage.backend.sales.dto.DepartmentGrowthReport.Status;
import com.intermanage.backend.sales.dto.DepartmentGrowthReport.StoreDepartment;
import com.intermanage.backend.sales.dto.DepartmentGrowthReport.StoreGrowth;
import com.intermanage.backend.sales.dto.DepartmentGrowthReport.Verdict;
import com.intermanage.backend.sales.entity.DepartmentGrowthNote;
import com.intermanage.backend.sales.mapper.DepartmentGrowthMapper;
import com.intermanage.backend.sales.repository.DepartmentGrowthNoteRepository;
import com.intermanage.backend.sales.repository.SaleRepository;
import com.intermanage.backend.staff.component.ScheduleCalendar;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Działy na tle sklepu. Wzrost całego sklepu to średnia, która chowa działy rosnące dużo szybciej albo dużo wolniej.
 * Raport wyłapuje rejony odstające o {@link #THRESHOLD} p.p. od wzrostu sklepu i bez AI liczy, skąd różnica:
 * <ul>
 * <li>różnica w zł ({@code excess}) = sprzedaż działu − sprzedaż z okresu porównania × wzrost całego sklepu; tak samo
 * liczy się każdy artykuł, więc artykuły i przyczyny sumują się dokładnie do działu;</li>
 * <li>przyczyny artykułu: nowy w okresie, zniknął, sprzedaż w dniach promocji, a reszta to cena (zmiana średniej ceny
 * poza promocją × ilość) i popyt, przy przerwie w sprzedaży liczony jako brak towaru;</li>
 * <li>sklepy porównania (dostępne osobie i zaprzyjaźnione): ten sam dział wobec wzrostu ich całego sklepu, te same
 * artykuły (połączone, po oficjalnym EAN-ie albo krajowym ITM8) i to, co one sprzedają, a my nie.</li>
 * </ul>
 * Model AI tylko wyjaśnia gotowe fakty ({@link #notes}), a odpowiedź zapisuje się po ich skrócie, jak w okazjach
 * cenowych. Wynik liczenia czeka w pamięci {@link #CACHE_MINUTES} minut.
 */
@Service
public class DepartmentGrowthService {

    private static final Logger log = LoggerFactory.getLogger(DepartmentGrowthService.class);

    /** O ile p.p. dział odstaje od wzrostu sklepu, żeby szukać przyczyny. */
    static final BigDecimal THRESHOLD = BigDecimal.TEN;
    /** W innym sklepie „tak samo” znaczy co najmniej tyle p.p. w tę samą stronę. */
    static final BigDecimal SAME_THRESHOLD = BigDecimal.valueOf(5);
    /** Dział z mniejszą częścią sprzedaży sklepu (w obu okresach) nie jest oceniany: % skacze od kilku sztuk. */
    static final BigDecimal MIN_SHARE_PERCENT = new BigDecimal("0.3");
    /** Działów na jedno zapytanie do modelu; strona pyta tylko o dział, który osoba rozwinie. */
    public static final int NOTE_BATCH = 6;

    /** Artykuły działu sprawdzane pod kątem przerw w sprzedaży: te z największym wpływem. */
    private static final int GAP_ARTICLES = 150;
    private static final int ARTICLES = 12;
    private static final int FAMILIES = 6;
    private static final int CANDIDATES = 10;
    /** W faktach dla modelu mniej artykułów niż na ekranie, żeby zapytanie było krótkie. */
    private static final int FACT_ARTICLES = 8;
    /** Artykuł schodzi regularnie, gdy poza przerwą sprzedał się w co najmniej 60% dni. */
    private static final double REGULAR_DAYS = 0.6;
    private static final int MIN_GAP_DAYS = 3;
    private static final int MAX_GAP_DAYS = 14;
    /** Święto tuż po okresie też robi zakupy w okresie. */
    private static final int DAYS_BEFORE_HOLIDAY = 7;

    /** Zapytań do modelu naraz i czekanie na wolne miejsce (Cloudflare zrywa żądanie po 100 s). */
    private static final int MODEL_REQUESTS = 6;
    private static final int MODEL_WAIT_SECONDS = 40;

    private static final int CACHE_MINUTES = 10;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final MathContext MATH = MathContext.DECIMAL64;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d.MM.yyyy");
    private static final String[] ALL_CODES = {};
    /** Zmiana instrukcji modelu = nowa wersja, żeby stare wyjaśnienia nie wracały. */
    private static final String FACTS_VERSION = "v2";

    private static final Map<CauseKind, String> CAUSE_NAMES = Map.of(
            CauseKind.NEW_ARTICLES, "nowe artykuły", CauseKind.LOST_ARTICLES, "artykuły, które zniknęły",
            CauseKind.PROMOTION, "promocje", CauseKind.STOCK_GAPS, "braki towaru", CauseKind.PRICE, "cena",
            CauseKind.DEMAND, "popyt");

    /** Okres porównania (zwykle ten sam rok temu) i aktualny, oba końce włącznie. */
    public record Periods(LocalDate previousFrom, LocalDate previousTo, LocalDate currentFrom, LocalDate currentTo) {

        void check() {
            ReportPeriod.check(previousFrom, previousTo, ReportPeriod.MAX_DAYS, "Okres porównania");
            ReportPeriod.check(currentFrom, currentTo);
            if (!previousTo.isBefore(currentFrom)) {
                throw ApiException.badRequest("Okres porównania musi się kończyć przed okresem aktualnym");
            }
        }
    }

    private final SaleRepository sales;
    private final StoreRepository stores;
    private final NomenclatureRepository nomenclatures;
    private final DepartmentGrowthNoteRepository notes;
    private final CounterReportService counterReport;
    private final ArticleStoreLinkService articleLinks;
    private final DepartmentGrowthModel model;
    private final DepartmentGrowthMapper mapper;
    private final HeavyQueries heavy;
    private final TransactionTemplate readOnly;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<Computed>> loading = new ConcurrentHashMap<>();
    /** Rośnie przy każdej zmianie połączeń artykułów: wynik liczony przed nią nie trafia pod nowy klucz pamięci. */
    private final AtomicLong linksVersion = new AtomicLong();
    /** Te same działy sklepu powstają po kolei, więc drugie żądanie bierze je z bazy; różne działy idą równolegle. */
    private final Map<String, Object> noteLocks = new ConcurrentHashMap<>();
    private final Semaphore modelRequests = new Semaphore(MODEL_REQUESTS, true);

    public DepartmentGrowthService(SaleRepository sales, StoreRepository stores,
            NomenclatureRepository nomenclatures, DepartmentGrowthNoteRepository notes,
            CounterReportService counterReport, ArticleStoreLinkService articleLinks, DepartmentGrowthModel model,
            DepartmentGrowthMapper mapper, HeavyQueries heavy, PlatformTransactionManager transactions) {
        this.sales = sales;
        this.stores = stores;
        this.nomenclatures = nomenclatures;
        this.notes = notes;
        this.counterReport = counterReport;
        this.articleLinks = articleLinks;
        this.model = model;
        this.mapper = mapper;
        this.heavy = heavy;
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
    }

    /** Raport z zapisanymi już wyjaśnieniami; brakujące dopisuje {@link #notes}. */
    public DepartmentGrowthReport report(UUID storeId, UUID userId, Periods periods) {
        Computed computed = computed(storeId, userId, periods);
        Map<String, DepartmentGrowthReport.Note> saved = saved(storeId, computed.departments);
        return new DepartmentGrowthReport(periods.previousFrom, periods.previousTo, periods.currentFrom,
                periods.currentTo, THRESHOLD, model.available(), computed.problem, computed.calendar,
                computed.stores, computed.departments.stream()
                        .map(built -> built.hash == null ? built.department
                                : withNote(built.department, saved.get(built.hash)))
                        .toList());
    }

    /**
     * Wyjaśnienia działów {@code codes} (najwyżej {@link #NOTE_BATCH}): zapisane z bazy, brakujące jednym zapytaniem
     * do modelu. Dział, który nie odstaje, nie ma wyjaśnienia. Bez skonfigurowanego modelu tylko zapisane.
     */
    public List<DepartmentGrowthReport.NoteItem> notes(UUID storeId, UUID userId, Periods periods,
            List<String> codes) {
        if (codes.size() > NOTE_BATCH) {
            throw ApiException.badRequest("Najwyżej " + NOTE_BATCH + " działów naraz");
        }
        Computed computed = computed(storeId, userId, periods);
        Set<String> wanted = new LinkedHashSet<>(codes);
        List<Built> departments = computed.departments.stream()
                .filter(built -> built.hash != null && wanted.contains(built.department.code())).toList();
        Map<String, DepartmentGrowthReport.Note> found;
        synchronized (noteLocks.computeIfAbsent(storeId + "|" + String.join(",", wanted), key -> new Object())) {
            found = new HashMap<>(saved(storeId, departments));
            List<Built> missing = departments.stream().filter(built -> !found.containsKey(built.hash)).toList();
            if (!missing.isEmpty() && model.available()) {
                found.putAll(ask(storeId, userId, computed.common, missing));
            }
        }
        return departments.stream().filter(built -> found.containsKey(built.hash))
                .map(built -> new DepartmentGrowthReport.NoteItem(built.department.code(), found.get(built.hash)))
                .toList();
    }

    /** Fakty odstających działów dla asystenta: te same co do wyjaśnień (kod działu → fakty). */
    public Map<String, String> facts(UUID storeId, UUID userId, Periods periods) {
        Map<String, String> result = new LinkedHashMap<>();
        for (Built built : computed(storeId, userId, periods).departments) {
            if (built.facts != null) {
                result.put(built.department.code(), built.facts);
            }
        }
        return result;
    }

    private static Department withNote(Department one, DepartmentGrowthReport.Note note) {
        return new Department(one.code(), one.name(), one.status(), one.previous(), one.current(), one.growth(),
                one.difference(), one.excess(), one.previousMargin(), one.currentMargin(), one.causes(),
                one.families(), one.articles(), one.stores(), one.candidates(), note);
    }

    private Map<String, DepartmentGrowthReport.Note> saved(UUID storeId, List<Built> departments) {
        List<String> hashes = departments.stream().map(Built::hash).filter(hash -> hash != null).toList();
        if (hashes.isEmpty()) {
            return Map.of();
        }
        return readOnly.execute(status -> notes.findByStoreIdAndFactsHashIn(storeId, hashes).stream()
                .collect(Collectors.toMap(DepartmentGrowthNote::getFactsHash, mapper::toNote, (a, b) -> a)));
    }

    /** Jedno zapytanie do modelu na brakujące działy; zapis bez transakcji na czas zapytania. */
    private Map<String, DepartmentGrowthReport.Note> ask(UUID storeId, UUID userId, String common,
            List<Built> missing) {
        List<DepartmentGrowthModel.Answer> answers;
        String codes = missing.stream().map(built -> built.department.code()).collect(Collectors.joining(", "));
        acquireModel();
        long started = System.nanoTime();
        try {
            answers = AiUsageMeter.call(AiUsageMeter.scope(storeId, userId),
                    () -> model.explain(common, missing.stream().map(Built::facts).toList()));
        } catch (GeminiJsonClient.Unavailable e) {
            log.warn("Działy {} sklepu {} bez wyjaśnienia po {} ms: {}", codes, storeId, millisSince(started),
                    e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Model nie wyjaśnił działów odstających od sklepu", e);
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Model AI nie odpowiedział, spróbuj jeszcze raz");
        } finally {
            modelRequests.release();
        }
        List<DepartmentGrowthNote> created = new ArrayList<>();
        for (int i = 0; i < missing.size() && i < answers.size(); i++) {
            DepartmentGrowthModel.Answer answer = answers.get(i);
            if (answer != null) {
                Built built = missing.get(i);
                created.add(new DepartmentGrowthNote(storeId, built.department.code(), built.hash, answer.why(),
                        answer.otherStores(), answer.actions(), answer.caution(), answer.confidence()));
            }
        }
        log.info("Działy {} sklepu {}: {} wyjaśnień w {} ms", codes, storeId, created.size(), millisSince(started));
        if (created.isEmpty()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Model AI nie podał wyjaśnienia, spróbuj jeszcze raz");
        }
        notes.saveAll(created);
        return created.stream().collect(Collectors.toMap(DepartmentGrowthNote::getFactsHash, mapper::toNote));
    }

    private void acquireModel() {
        try {
            if (modelRequests.tryAcquire(MODEL_WAIT_SECONDS, TimeUnit.SECONDS)) {
                return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Model AI jest zajęty, spróbuj za chwilę");
    }

    private static long millisSince(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }

    // --- pamięć wyników ---

    private record Cached(Computed data, Instant at) {
    }

    /** {@code common}: okresy i wzrost całych sklepów, wspólny początek zapytania do modelu. */
    private record Computed(String problem, List<String> calendar, List<StoreGrowth> stores,
            List<Built> departments, String common) {
    }

    /** Dział z faktami dla modelu i ich skrótem; dział, który nie odstaje, ma {@code null}. */
    private record Built(Department department, String facts, String hash) {
    }

    /** Połączenie artykułów zmienia pary artykułów sklepów, więc raport liczy się od nowa. */
    @TransactionalEventListener(fallbackExecution = true)
    void linksChanged(ArticleLinksChanged event) {
        linksVersion.incrementAndGet();
        cache.clear();
    }

    private Computed computed(UUID storeId, UUID userId, Periods periods) {
        periods.check();
        SaleRepository.Coverage coverage = readOnly.execute(status -> sales.findCoverage(storeId));
        // Nowy import przesuwa ostatni dzień sprzedaży, więc nie czeka na wygaśnięcie pamięci.
        String key = storeId + "|" + userId + "|" + periods + "|" + coverage.getLastDate() + "|" + linksVersion.get();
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
            Computed data = compute(storeId, userId, periods, coverage);
            log.info("Działy na tle sklepu {} policzone w {} ms", storeId,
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

    // --- liczenie ---

    /** Sprzedaż artykułu w okresie porównania ({@code p}) i aktualnym ({@code c}), z częścią z dni promocji. */
    record Sold(String itm8, String subfamily, String name, String ean, String brand, Sum p, Sum c, Sum promoP,
            Sum promoC) {

        /** O ile więcej (mniej) niż przy wzroście {@code factor}. */
        BigDecimal excess(BigDecimal factor) {
            return c.gross.subtract(p.gross.multiply(factor, MATH));
        }
    }

    record Sum(BigDecimal quantity, BigDecimal gross) {
        static final Sum ZERO = new Sum(BigDecimal.ZERO, BigDecimal.ZERO);

        Sum plus(Sum other) {
            return new Sum(quantity.add(other.quantity), gross.add(other.gross));
        }

        Sum minus(Sum other) {
            return new Sum(quantity.subtract(other.quantity), gross.subtract(other.gross));
        }

        boolean sold() {
            return quantity.signum() > 0 && gross.signum() > 0;
        }

        BigDecimal price() {
            return sold() ? gross.divide(quantity, MATH) : null;
        }
    }

    /** Sprzedaż rejonu z marżą obu okresów. */
    private static final class Region {
        private BigDecimal previous = BigDecimal.ZERO;
        private BigDecimal current = BigDecimal.ZERO;
        private BigDecimal previousMargin = BigDecimal.ZERO;
        private BigDecimal currentMargin = BigDecimal.ZERO;

        private void add(SaleRepository.ComparisonRow row) {
            previous = previous.add(row.getPreviousSaleValueGross());
            current = current.add(row.getCurrentSaleValueGross());
            previousMargin = previousMargin.add(row.getPreviousMarginValue());
            currentMargin = currentMargin.add(row.getCurrentMarginValue());
        }
    }

    /** Sprzedaż sklepu: cały sklep, rejony i artykuły. {@code byKey}: ten sam towar w innym sklepie. */
    private record StoreData(CounterReport.Option store, Region total, Map<String, Region> regions,
            List<Sold> articles, Map<String, Sold> byKey) {

        BigDecimal growth() {
            return DepartmentGrowthService.growth(total.previous, total.current);
        }
    }

    private Computed compute(UUID storeId, UUID userId, Periods periods, SaleRepository.Coverage coverage) {
        Store own = readOnly.execute(status -> stores.findById(storeId)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego sklepu")));
        CounterReport.Option ours = new CounterReport.Option(storeId, own.getNumber(), own.getName(), false);
        String problem = problem(coverage, periods);
        if (problem != null) {
            return new Computed(problem, List.of(),
                    List.of(new StoreGrowth(storeId, ours.number(), ours.name(), null, null, null, false)),
                    List.of(), "");
        }
        List<CounterReport.Option> others = readOnly.execute(status -> counterReport.options(storeId, userId));
        List<UUID> ids = new ArrayList<>(List.of(storeId));
        others.forEach(other -> ids.add(other.id()));
        ArticleLinks links = articleLinks.between(ids);

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<StoreData> ourData = pool.submit(() -> load(ours, periods, links, pool));
            Map<UUID, Future<StoreData>> otherData = new LinkedHashMap<>();
            for (CounterReport.Option other : others) {
                otherData.put(other.id(), pool.submit(() -> {
                    SaleRepository.Coverage theirs = readOnly.execute(status -> sales.findCoverage(other.id()));
                    return problem(theirs, periods) == null ? load(other, periods, links, pool) : null;
                }));
            }
            Future<Map<String, String>> names = pool.submit(() -> readOnly.execute(status -> nomenclatures
                    .findAllByStore(storeId).stream().collect(Collectors.toMap(Nomenclature::getCode,
                            one -> one.getName().replaceFirst("^\\d+[_ ]+", "").strip(), (a, b) -> a))));

            StoreData mine = get(ourData);
            List<StoreData> compared = new ArrayList<>();
            List<StoreGrowth> growths = new ArrayList<>();
            growths.add(growthOf(ours, mine));
            for (CounterReport.Option other : others) {
                StoreData data = get(otherData.get(other.id()));
                // Sklep bez sprzedaży w okresie porównania nie ma wzrostu, do którego można odnieść dział.
                boolean usable = data != null && data.growth() != null;
                growths.add(growthOf(other, usable ? data : null));
                if (usable) {
                    compared.add(data);
                }
            }
            if (mine.growth() == null) {
                return new Computed("W okresie porównania sklep nie ma sprzedaży", List.of(), growths, List.of(), "");
            }
            return build(storeId, periods, mine, compared, growths, links, get(names));
        }
    }

    /** Dlaczego sprzedaż sklepu nie obejmuje obu okresów; {@code null} = obejmuje. */
    private static String problem(SaleRepository.Coverage coverage, Periods periods) {
        if (coverage.getLastDate() == null) {
            return "Sklep nie ma wgranej sprzedaży";
        }
        if (coverage.getFirstDate().isAfter(periods.previousFrom)) {
            return "Sprzedaż sklepu jest wgrana dopiero od " + DAY.format(coverage.getFirstDate())
                    + ", a okres porównania zaczyna się " + DAY.format(periods.previousFrom);
        }
        if (coverage.getLastDate().isBefore(periods.currentTo)) {
            return "Sprzedaż sklepu jest wgrana tylko do " + DAY.format(coverage.getLastDate())
                    + ", a okres kończy się " + DAY.format(periods.currentTo);
        }
        return null;
    }

    private static StoreGrowth growthOf(CounterReport.Option store, StoreData data) {
        return data == null
                ? new StoreGrowth(store.id(), store.number(), store.name(), null, null, null, false)
                : new StoreGrowth(store.id(), store.number(), store.name(), data.total.previous, data.total.current,
                        data.growth(), true);
    }

    private StoreData load(CounterReport.Option store, Periods periods, ArticleLinks links, ExecutorService pool) {
        Future<List<SaleRepository.ComparisonArticle>> rows = pool.submit(() -> read(false,
                () -> List.copyOf(sales.compareAllArticles(store.id(), periods.previousFrom, periods.previousTo,
                        periods.currentFrom, periods.currentTo, ALL_CODES, "ALL"))));
        Map<String, Sum> promoP = new HashMap<>();
        Map<String, Sum> promoC = new HashMap<>();
        List<SaleRepository.PromotionArticle> promotions = read(true,
                () -> List.copyOf(sales.sumPromotionArticles(store.id(), periods.previousFrom, periods.previousTo,
                        periods.currentFrom, periods.currentTo, periods.previousFrom, periods.currentTo,
                        PromotionReportService.PRICE_FACTOR, PromotionReportService.MIN_REFERENCE_DAYS, ALL_CODES)));
        for (SaleRepository.PromotionArticle row : promotions) {
            ("p".equals(row.getPeriod()) ? promoP : promoC).merge(row.getItm8(),
                    new Sum(row.getQuantity(), row.getSaleValueGross()), Sum::plus);
        }
        Region total = new Region();
        Map<String, Region> regions = new TreeMap<>();
        List<Sold> articles = new ArrayList<>();
        Map<String, Sold> byKey = new HashMap<>();
        for (SaleRepository.ComparisonArticle row : get(rows)) {
            total.add(row);
            String subfamily = row.getSubfamilyCode();
            if (subfamily == null || subfamily.length() < 2) {
                continue;
            }
            regions.computeIfAbsent(subfamily.substring(0, 2), code -> new Region()).add(row);
            Sold sold = new Sold(row.getCode(), subfamily, row.getName(), row.getEan(), row.getBrand(),
                    new Sum(row.getPreviousQuantity(), row.getPreviousSaleValueGross()),
                    new Sum(row.getCurrentQuantity(), row.getCurrentSaleValueGross()),
                    promoP.getOrDefault(row.getCode(), Sum.ZERO), promoC.getOrDefault(row.getCode(), Sum.ZERO));
            articles.add(sold);
            byKey.merge(key(links, store.id(), sold), sold, DepartmentGrowthService::merge);
        }
        return new StoreData(store, total, regions, articles, byKey);
    }

    private static Sold merge(Sold a, Sold b) {
        return new Sold(a.itm8, a.subfamily, a.name, a.ean, a.brand, a.p.plus(b.p), a.c.plus(b.c),
                a.promoP.plus(b.promoP), a.promoC.plus(b.promoC));
    }

    /** Klucz towaru wspólny dla sklepów jak w gorszej marży, tylko kod lokalny bez EAN-u zostaje w swoim sklepie. */
    private static String key(ArticleLinks links, UUID storeId, Sold sold) {
        String key = MarginGapService.key(links, storeId, sold.itm8, sold.ean);
        return unpaired(key, sold.itm8) ? key + "|" + storeId : key;
    }

    /** Kod nadany w sklepie, bez połączenia i oficjalnego EAN-u: w innym sklepie to inny towar. */
    private static boolean unpaired(String key, String itm8) {
        return key.startsWith("I") && JoinedSales.isLocal(itm8);
    }

    private Computed build(UUID storeId, Periods periods, StoreData mine, List<StoreData> compared,
            List<StoreGrowth> growths, ArticleLinks links, Map<String, String> names) {
        BigDecimal factor = mine.total.current.divide(mine.total.previous, MATH);
        BigDecimal storeGrowth = mine.growth();
        BigDecimal minimum = mine.total.current.max(mine.total.previous).multiply(MIN_SHARE_PERCENT)
                .divide(HUNDRED, MATH);

        Map<String, Status> statuses = new LinkedHashMap<>();
        mine.regions.forEach((code, region) -> statuses.put(code, status(code, region, storeGrowth, minimum)));
        Map<String, List<Sold>> byRegion = mine.articles.stream()
                .filter(sold -> evaluated(statuses.get(sold.subfamily.substring(0, 2))))
                .collect(Collectors.groupingBy(sold -> sold.subfamily.substring(0, 2)));
        Map<String, Gaps> gaps = gaps(storeId, periods, byRegion.values(), factor);

        List<String> calendar = calendar(periods);
        String common = common(periods, mine, compared, calendar);
        List<Built> departments = new ArrayList<>();
        mine.regions.forEach((code, region) -> {
            Status status = statuses.get(code);
            BigDecimal growth = growth(region.previous, region.current);
            BigDecimal excess = money(region.current.subtract(region.previous.multiply(factor, MATH)));
            BigDecimal difference = growth == null ? null : growth.subtract(storeGrowth);
            boolean evaluated = evaluated(status);
            List<Sold> articles = byRegion.getOrDefault(code, List.of());
            Department department = new Department(code, names.get(code), status, region.previous, region.current,
                    growth, difference, excess, Percent.of(region.previousMargin, region.previous),
                    Percent.of(region.currentMargin, region.current),
                    evaluated ? causes(articles, factor, gaps) : List.of(),
                    evaluated ? families(articles, factor, names) : List.of(),
                    evaluated ? articles(storeId, articles, factor, gaps, compared, links, status) : List.of(),
                    evaluated ? compared.stream().map(other -> compare(code, other, difference)).toList() : List.of(),
                    status == Status.BELOW ? candidates(code, mine, compared, links) : List.of(), null);
            String facts = evaluated ? facts(department, compared) : null;
            departments.add(new Built(department, facts, facts == null ? null : hash(common + "\n" + facts)));
        });
        departments.sort(Comparator.comparing((Built built) -> built.department.excess()).reversed());
        return new Computed(null, calendar, growths, List.copyOf(departments), common);
    }

    private static boolean evaluated(Status status) {
        return status == Status.ABOVE || status == Status.BELOW;
    }

    private static Status status(String code, Region region, BigDecimal storeGrowth, BigDecimal minimum) {
        BigDecimal growth = growth(region.previous, region.current);
        BigDecimal difference = growth == null ? null : growth.subtract(storeGrowth);
        if (growth == null ? region.current.signum() <= 0 : difference.abs().compareTo(THRESHOLD) < 0) {
            return Status.WITHIN;
        }
        // Torby i materiały sklepu to nie towar: nie ma czego wyjaśniać ani wprowadzać gdzie indziej.
        if (RegionGroups.isNotGoods(code) || region.previous.max(region.current).compareTo(minimum) < 0) {
            return Status.TOO_SMALL;
        }
        // Dział bez sprzedaży w okresie porównania jest nowy: rośnie z definicji.
        return growth == null || difference.signum() > 0 ? Status.ABOVE : Status.BELOW;
    }

    // --- przyczyny ---

    /** Najdłuższa przerwa w sprzedaży artykułu schodzącego regularnie, w okresie porównania i aktualnym. */
    record Gaps(Integer previous, Integer current) {
        static final Gaps NONE = new Gaps(null, null);
    }

    private Map<String, Gaps> gaps(UUID storeId, Periods periods, Collection<List<Sold>> regions,
            BigDecimal factor) {
        String[] itm8s = regions.stream()
                .flatMap(articles -> articles.stream().filter(sold -> sold.p.sold() && sold.c.sold())
                        .sorted(byWeight(factor)).limit(GAP_ARTICLES))
                .map(Sold::itm8).distinct().toArray(String[]::new);
        if (itm8s.length == 0) {
            return Map.of();
        }
        long previousDays = ChronoUnit.DAYS.between(periods.previousFrom, periods.previousTo) + 1;
        long currentDays = ChronoUnit.DAYS.between(periods.currentFrom, periods.currentTo) + 1;
        Map<String, Gaps> result = new HashMap<>();
        for (SaleRepository.SalePresence row : read(false, () -> sales.findSalePresence(storeId, itm8s,
                periods.previousFrom, periods.previousTo, periods.currentFrom, periods.currentTo))) {
            boolean previous = "p".equals(row.getPeriod());
            Integer gap = gap(row.getSaleDays(), row.getLongestGap(), previous ? previousDays : currentDays);
            if (gap != null) {
                result.merge(row.getItm8(), previous ? new Gaps(gap, null) : new Gaps(null, gap),
                        (a, b) -> new Gaps(a.previous != null ? a.previous : b.previous,
                                a.current != null ? a.current : b.current));
            }
        }
        return result;
    }

    /** Przerwa, która wygląda na brak towaru; {@code null}, gdy krótka albo artykuł i tak schodzi rzadko. */
    static Integer gap(int saleDays, int longestGap, long days) {
        long minimum = Math.clamp(days / 7, MIN_GAP_DAYS, MAX_GAP_DAYS);
        return longestGap >= minimum && saleDays >= MIN_GAP_DAYS
                && saleDays >= REGULAR_DAYS * (days - longestGap) ? longestGap : null;
    }

    /**
     * Różnica artykułu wobec wzrostu sklepu ({@code factor}) podzielona na przyczyny; suma wartości to
     * {@link Sold#excess}.
     */
    static Map<CauseKind, BigDecimal> split(Sold sold, BigDecimal factor, Gaps gaps) {
        Map<CauseKind, BigDecimal> parts = new EnumMap<>(CauseKind.class);
        BigDecimal excess = sold.excess(factor);
        if (!sold.p.sold() || !sold.c.sold()) {
            parts.put(sold.c.sold() ? CauseKind.NEW_ARTICLES : CauseKind.LOST_ARTICLES, excess);
            return parts;
        }
        BigDecimal promotion = sold.promoC.gross.subtract(sold.promoP.gross.multiply(factor, MATH));
        BigDecimal rest = excess.subtract(promotion);
        Sum before = sold.p.minus(sold.promoP);
        Sum after = sold.c.minus(sold.promoC);
        BigDecimal price = before.sold() && after.sold()
                ? after.price().subtract(before.price()).multiply(after.quantity, MATH)
                : BigDecimal.ZERO;
        BigDecimal volume = rest.subtract(price);
        boolean missing = volume.signum() < 0 && gaps.current != null
                || volume.signum() > 0 && gaps.previous != null;
        parts.put(CauseKind.PROMOTION, promotion);
        parts.put(CauseKind.PRICE, price);
        parts.put(missing ? CauseKind.STOCK_GAPS : CauseKind.DEMAND, volume);
        return parts;
    }

    /** Od największej; przyczyny poniżej 1 zł pomijamy. */
    private static List<Cause> causes(List<Sold> articles, BigDecimal factor, Map<String, Gaps> gaps) {
        Map<CauseKind, BigDecimal> total = new EnumMap<>(CauseKind.class);
        for (Sold sold : articles) {
            split(sold, factor, gaps.getOrDefault(sold.itm8, Gaps.NONE))
                    .forEach((kind, value) -> total.merge(kind, value, BigDecimal::add));
        }
        return total.entrySet().stream().map(entry -> new Cause(entry.getKey(), money(entry.getValue())))
                .filter(cause -> cause.value().abs().compareTo(BigDecimal.ONE) >= 0)
                .sorted(Comparator.comparing((Cause cause) -> cause.value().abs()).reversed()).toList();
    }

    private static List<Family> families(List<Sold> articles, BigDecimal factor, Map<String, String> names) {
        Map<String, BigDecimal[]> sums = new TreeMap<>();
        for (Sold sold : articles) {
            String code = sold.subfamily.substring(0, Math.min(4, sold.subfamily.length()));
            sums.merge(code, new BigDecimal[] {sold.p.gross, sold.c.gross},
                    (a, b) -> new BigDecimal[] {a[0].add(b[0]), a[1].add(b[1])});
        }
        return sums.entrySet().stream()
                .map(entry -> new Family(entry.getKey(), names.get(entry.getKey()), entry.getValue()[0],
                        entry.getValue()[1], growth(entry.getValue()[0], entry.getValue()[1]),
                        money(entry.getValue()[1].subtract(entry.getValue()[0].multiply(factor, MATH)))))
                .sorted(Comparator.comparing((Family family) -> family.excess().abs()).reversed())
                .limit(FAMILIES).toList();
    }

    private static Comparator<Sold> byWeight(BigDecimal factor) {
        return Comparator.comparing((Sold sold) -> sold.excess(factor).abs()).reversed().thenComparing(Sold::itm8);
    }

    /** Artykuły, które najmocniej ciągną dział w stronę jego różnicy. */
    private static List<Article> articles(UUID storeId, List<Sold> articles, BigDecimal factor,
            Map<String, Gaps> gaps, List<StoreData> compared, ArticleLinks links, Status status) {
        int sign = status == Status.ABOVE ? 1 : -1;
        return articles.stream().filter(sold -> sold.excess(factor).signum() == sign)
                .sorted(byWeight(factor)).limit(ARTICLES)
                .map(sold -> article(storeId, sold, factor, gaps.getOrDefault(sold.itm8, Gaps.NONE), compared, links))
                .toList();
    }

    private static Article article(UUID storeId, Sold sold, BigDecimal factor, Gaps gaps, List<StoreData> compared,
            ArticleLinks links) {
        BigDecimal excess = sold.excess(factor);
        CauseKind cause = split(sold, factor, gaps).entrySet().stream()
                .max(Comparator.comparing(entry -> entry.getValue().multiply(BigDecimal.valueOf(excess.signum()))))
                .map(Map.Entry::getKey).orElseThrow();
        String key = key(links, storeId, sold);
        List<ArticleStore> perStore = new ArrayList<>();
        for (StoreData other : compared) {
            Sold theirs = other.byKey.get(key);
            Presence presence = theirs != null && theirs.c.sold() ? Presence.SOLD
                    : theirs == null && unpaired(MarginGapService.key(links, storeId, sold.itm8, sold.ean), sold.itm8)
                            ? Presence.UNKNOWN : Presence.NOT_SOLD;
            perStore.add(theirs == null ? new ArticleStore(other.store.id(), presence, null, null, null, null)
                    : new ArticleStore(other.store.id(), presence, theirs.p.gross, theirs.c.gross,
                            growth(theirs.p.gross, theirs.c.gross), Percent.of(theirs.promoC.gross, theirs.c.gross)));
        }
        ArticleLinkSource link = compared.isEmpty() ? null : new ArticleLinkSource(storeId, sold.itm8,
                links.linkId(storeId, sold.itm8) != null,
                perStore.stream().anyMatch(one -> one.presence() == Presence.UNKNOWN));
        return new Article(sold.itm8, sold.ean, sold.name, sold.brand, sold.p.gross, sold.c.gross,
                growth(sold.p.gross, sold.c.gross), money(excess), sold.p.quantity, sold.c.quantity,
                scaled(sold.p.price()), scaled(sold.c.price()), Percent.of(sold.promoP.gross, sold.p.gross),
                Percent.of(sold.promoC.gross, sold.c.gross), gaps.previous, gaps.current, cause,
                List.copyOf(perStore), link);
    }

    // --- inne sklepy ---

    private static StoreDepartment compare(String code, StoreData other, BigDecimal ourDifference) {
        Region region = other.regions.get(code);
        BigDecimal growth = region == null ? null : growth(region.previous, region.current);
        if (growth == null) {
            return new StoreDepartment(other.store.id(), Verdict.NO_DATA, region == null ? null : region.previous,
                    region == null ? null : region.current, null, null);
        }
        BigDecimal difference = growth.subtract(other.growth());
        int ourSign = ourDifference == null ? 1 : ourDifference.signum();
        Verdict verdict = difference.abs().compareTo(SAME_THRESHOLD) < 0 ? Verdict.NORMAL
                : difference.signum() == ourSign ? Verdict.SAME : Verdict.OPPOSITE;
        return new StoreDepartment(other.store.id(), verdict, region.previous, region.current, growth, difference);
    }

    /**
     * Artykuły działu sprzedawane teraz w innych sklepach, a u nas wcale, od największej sprzedaży. Kod lokalny bez
     * pary pomijamy, bo możemy mieć ten sam towar pod swoim kodem.
     */
    private static List<Candidate> candidates(String code, StoreData mine, List<StoreData> compared,
            ArticleLinks links) {
        record Offer(StoreData store, Sold sold) {
        }
        Map<String, List<Offer>> offers = new LinkedHashMap<>();
        for (StoreData other : compared) {
            other.byKey.forEach((key, sold) -> {
                Sold ours = mine.byKey.get(key);
                if (sold.subfamily.startsWith(code) && sold.c.sold() && (ours == null || !ours.c.sold())
                        && !unpaired(MarginGapService.key(links, other.store.id(), sold.itm8, sold.ean), sold.itm8)) {
                    offers.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new Offer(other, sold));
                }
            });
        }
        return offers.values().stream().map(list -> {
            Offer best = list.stream().max(Comparator.comparing(offer -> offer.sold.c.gross)).orElseThrow();
            return new Candidate(best.store.store.id(), best.sold.itm8, best.sold.ean, best.sold.name,
                    best.sold.brand, best.sold.c.gross, best.sold.c.quantity, list.size());
        }).sorted(Comparator.comparing(Candidate::current).reversed().thenComparing(Candidate::itm8))
                .limit(CANDIDATES).toList();
    }

    // --- kalendarz ---

    /**
     * Święta i niedziele handlowe, które wypadły inaczej w obu okresach (np. Wielkanoc w innym tygodniu): przesuwają
     * sprzedaż działów bez żadnej przyczyny w sklepie. Święto tydzień po okresie też się liczy.
     */
    static List<String> calendar(Periods periods) {
        Map<String, LocalDate> before = holidays(periods.previousFrom, periods.previousTo);
        Map<String, LocalDate> now = holidays(periods.currentFrom, periods.currentTo);
        Set<String> names = new LinkedHashSet<>(now.keySet());
        names.addAll(before.keySet());
        List<String> result = new ArrayList<>();
        for (String name : names) {
            LocalDate a = before.get(name);
            LocalDate b = now.get(name);
            if (a == null || b == null) {
                result.add(name + (b != null ? " " + DAY.format(b) + ": w okresie porównania nie wypadało"
                        : " " + DAY.format(a) + " było w okresie porównania, teraz nie wypada"));
            } else if (Math.abs(ChronoUnit.DAYS.between(periods.previousFrom, a)
                    - ChronoUnit.DAYS.between(periods.currentFrom, b)) > 2) {
                result.add(name + ": " + DAY.format(b) + ", w okresie porównania " + DAY.format(a));
            }
        }
        long tradingBefore = tradingSundays(periods.previousFrom, periods.previousTo);
        long tradingNow = tradingSundays(periods.currentFrom, periods.currentTo);
        if (tradingBefore != tradingNow) {
            result.add("Niedziele handlowe: " + tradingNow + ", w okresie porównania " + tradingBefore);
        }
        return List.copyOf(result);
    }

    private static Map<String, LocalDate> holidays(LocalDate from, LocalDate to) {
        Map<String, LocalDate> result = new LinkedHashMap<>();
        from.datesUntil(to.plusDays(DAYS_BEFORE_HOLIDAY + 1L)).forEach(day -> {
            String name = ScheduleCalendar.holiday(day);
            if (name != null) {
                result.putIfAbsent(name, day);
            }
        });
        return result;
    }

    private static long tradingSundays(LocalDate from, LocalDate to) {
        return from.datesUntil(to.plusDays(1)).filter(ScheduleCalendar::isTradingSunday).count();
    }

    // --- fakty dla modelu ---

    private static String common(Periods periods, StoreData mine, List<StoreData> compared, List<String> calendar) {
        StringBuilder text = new StringBuilder("Okres ").append(DAY.format(periods.currentFrom)).append('-')
                .append(DAY.format(periods.currentTo)).append(" wobec ").append(DAY.format(periods.previousFrom))
                .append('-').append(DAY.format(periods.previousTo)).append(". Nasz sklep ")
                .append(mine.store.number()).append(": ").append(percent(mine.growth())).append('.');
        if (compared.isEmpty()) {
            text.append(" Innych sklepów z danymi nie ma.");
        } else {
            text.append(" Inne sklepy: ").append(compared.stream()
                    .map(other -> other.store.number() + " " + percent(other.growth()))
                    .collect(Collectors.joining(", "))).append('.');
        }
        if (!calendar.isEmpty()) {
            text.append(" Kalendarz: ").append(String.join("; ", calendar)).append('.');
        }
        return text.toString();
    }

    private static String facts(Department department, List<StoreData> compared) {
        Map<UUID, String> numbers = compared.stream()
                .collect(Collectors.toMap(other -> other.store.id(), other -> other.store.number()));
        StringBuilder text = new StringBuilder(department.status() == Status.ABOVE ? "NADWYŻKA " : "STRATA ")
                .append(department.code()).append(' ').append(or(department.name(), "")).append(": ")
                .append(zl(department.previous())).append(" → ").append(zl(department.current())).append(" (")
                .append(department.growth() == null ? "dział nowy w okresie" : percent(department.growth()) + ", "
                        + points(department.difference()) + " wobec sklepu")
                .append("), różnica ").append(signedZl(department.excess()));
        if (department.previousMargin() != null && department.currentMargin() != null) {
            text.append(", marża ").append(number(department.previousMargin(), 1)).append("% → ")
                    .append(number(department.currentMargin(), 1)).append('%');
        }
        text.append("\nPrzyczyny: ").append(department.causes().stream()
                .map(cause -> CAUSE_NAMES.get(cause.kind()) + " " + signedZl(cause.value()))
                .collect(Collectors.joining(", ")));
        text.append("\nRodziny: ").append(department.families().stream()
                .map(family -> or(family.name(), family.code()) + " " + change(family.previous(), family.current(),
                        family.growth()) + ", różnica " + signedZl(family.excess()))
                .collect(Collectors.joining("; ")));
        if (!department.stores().isEmpty()) {
            text.append("\nTen dział w innych sklepach: ").append(department.stores().stream()
                    .map(store -> numbers.get(store.storeId()) + ": " + switch (store.verdict()) {
                        case NO_DATA -> "brak danych";
                        case SAME -> percent(store.growth()) + ", " + points(store.difference())
                                + " wobec sklepu (tak samo jak u nas)";
                        case OPPOSITE -> percent(store.growth()) + ", " + points(store.difference())
                                + " wobec sklepu (odwrotnie niż u nas)";
                        case NORMAL -> percent(store.growth()) + ", " + points(store.difference())
                                + " wobec sklepu (jak cały sklep)";
                    }).collect(Collectors.joining("; ")));
        }
        text.append("\nArtykuły:");
        department.articles().stream().limit(FACT_ARTICLES)
                .forEach(article -> text.append("\n- ").append(fact(article, numbers)));
        if (!department.candidates().isEmpty()) {
            text.append("\nSprzedają inne sklepy, a my nie: ").append(department.candidates().stream()
                    .limit(FACT_ARTICLES)
                    .map(one -> or(one.name(), one.itm8()) + " (" + numbers.get(one.storeId()) + ": "
                            + zl(one.current()) + ")")
                    .collect(Collectors.joining("; ")));
        }
        return text.toString();
    }

    private static String fact(Article article, Map<UUID, String> numbers) {
        StringBuilder text = new StringBuilder(or(article.name(), article.itm8()));
        if (article.brand() != null && !article.brand().isBlank()) {
            text.append(" (").append(article.brand()).append(')');
        }
        text.append(": ").append(change(article.previous(), article.current(), article.growth()))
                .append(", różnica ").append(signedZl(article.excess())).append(", głównie ")
                .append(CAUSE_NAMES.get(article.cause()));
        if (article.previousPrice() != null && article.currentPrice() != null) {
            text.append(", średnia cena ").append(number(article.previousPrice(), 2)).append(" → ")
                    .append(number(article.currentPrice(), 2)).append(" zł");
        }
        if (positive(article.previousPromotion()) || positive(article.currentPromotion())) {
            text.append(", w promocji ").append(share(article.previousPromotion())).append(" → ")
                    .append(share(article.currentPromotion())).append(" sprzedaży");
        }
        if (article.previousGap() != null) {
            text.append(", w okresie porównania ").append(article.previousGap()).append(" dni bez sprzedaży");
        }
        if (article.currentGap() != null) {
            text.append(", teraz ").append(article.currentGap()).append(" dni bez sprzedaży");
        }
        for (ArticleStore store : article.stores()) {
            text.append("; ").append(numbers.get(store.storeId())).append(": ").append(switch (store.presence()) {
                case UNKNOWN -> "brak pary";
                case NOT_SOLD -> "nie sprzedaje";
                case SOLD -> change(store.previous(), store.current(), store.growth())
                        + (positive(store.currentPromotion()) ? ", w promocji " + share(store.currentPromotion()) : "");
            });
        }
        return text.toString();
    }

    private static String or(String value, String fallback) {
        return value != null && !value.isBlank() ? value : fallback;
    }

    private static boolean positive(BigDecimal value) {
        return value != null && value.signum() > 0;
    }

    private static String share(BigDecimal value) {
        return number(value == null ? BigDecimal.ZERO : value, 0) + "%";
    }

    private static String change(BigDecimal previous, BigDecimal current, BigDecimal growth) {
        return zl(previous) + " → " + zl(current) + (growth == null ? "" : " (" + percent(growth) + ")");
    }

    private static String number(BigDecimal value, int scale) {
        return value.setScale(scale, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
    }

    private static String zl(BigDecimal value) {
        return number(value, 0) + " zł";
    }

    private static String signedZl(BigDecimal value) {
        return (value.signum() > 0 ? "+" : "") + zl(value);
    }

    private static String percent(BigDecimal value) {
        return (value.signum() > 0 ? "+" : "") + number(value, 1) + "%";
    }

    private static String points(BigDecimal value) {
        return (value.signum() > 0 ? "+" : "") + number(value, 1) + " p.p.";
    }

    private static String hash(String facts) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((FACTS_VERSION + "|" + facts).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // --- pomocnicze ---

    /** Wzrost w %, do 1 miejsca; {@code null} bez sprzedaży w okresie porównania. */
    private static BigDecimal growth(BigDecimal previous, BigDecimal current) {
        return previous.signum() <= 0 ? null
                : current.subtract(previous).multiply(HUNDRED).divide(previous, 1, RoundingMode.HALF_UP);
    }

    private static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal scaled(BigDecimal value) {
        return value == null ? null : money(value);
    }

    /** Zapytanie we własnej transakcji tylko do odczytu, w limicie ciężkich zapytań ({@link HeavyQueries}). */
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
