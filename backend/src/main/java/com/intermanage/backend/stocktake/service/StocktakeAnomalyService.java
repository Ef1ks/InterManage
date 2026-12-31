package com.intermanage.backend.stocktake.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.ai.component.AiUsageMeter;
import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.HeavyQueries;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.inventory.component.InventoryComparison;
import com.intermanage.backend.inventory.entity.StoreInventory;
import com.intermanage.backend.inventory.service.StoreInventoryService;
import com.intermanage.backend.nomenclature.entity.Nomenclature;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.stocktake.component.AnomalyAnalyzer;
import com.intermanage.backend.stocktake.component.AnomalyFactsLoader;
import com.intermanage.backend.stocktake.component.AnomalyModel;
import com.intermanage.backend.stocktake.component.AnomalyReportBuilder;
import com.intermanage.backend.stocktake.component.AnomalyReportPdf;
import com.intermanage.backend.stocktake.component.StocktakeAnalyzer;
import com.intermanage.backend.stocktake.dto.AnomalyDtos;
import com.intermanage.backend.stocktake.dto.AnomalyDtos.Blocked;
import com.intermanage.backend.stocktake.dto.AnomalyFacts;
import com.intermanage.backend.stocktake.dto.AnomalyFacts.Article;
import com.intermanage.backend.stocktake.dto.AnomalyReport;
import com.intermanage.backend.stocktake.entity.AnomalyReportStatus;
import com.intermanage.backend.stocktake.entity.Stocktake;
import com.intermanage.backend.stocktake.entity.StocktakeAnomalyCheck;
import com.intermanage.backend.stocktake.entity.StocktakeAnomalyReport;
import com.intermanage.backend.stocktake.entity.StocktakeImport;
import com.intermanage.backend.stocktake.mapper.StocktakeAnomalyMapper;
import com.intermanage.backend.stocktake.repository.StocktakeAnomalyCheckRepository;
import com.intermanage.backend.stocktake.repository.StocktakeAnomalyRepository;
import com.intermanage.backend.stocktake.repository.StocktakeImportRepository;
import com.intermanage.backend.stocktake.repository.StocktakeRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

import tools.jackson.databind.json.JsonMapper;

/**
 * Raport anomalii: które marki i artykuły mają wspólne błędy. Źródłem jest wgrany wydruk albo trwająca inwentaryzacja
 * ({@code sourceId} to id jednego z nich). Raport powstaje w tle (fakty z bazy, opisy z modelu AI) i jest wspólny
 * dla wszystkich. Raport wydruku działu powstaje sam po wgraniu, każdy inny na żądanie, bo każdy kosztuje.
 */
@Service
public class StocktakeAnomalyService {

    private static final Logger log = LoggerFactory.getLogger(StocktakeAnomalyService.class);
    private static final String LOCK_PREFIX = "stocktake-anomalies:";
    /** Wydruk najwyżej tylu rejonów sprawdzamy w całości i od razu; większy dzieli się na rejony. */
    private static final int PRINT_REGIONS = 3;
    private static final int LONGEST_YEARS = 3;
    /** Poniżej tylu procent policzonych artykułów działu braki to głównie to, czego jeszcze nie zeskanowano. */
    private static final int COUNTED_PERCENT = 80;
    private static final int REGION = 2;

    /** Artykuły jednego działu. {@code counted}, {@code total} puste przy wydruku. */
    private record Part(String regions, List<Article> articles, Integer counted, Integer total, Blocked blocked) {
    }

    /** Inwentaryzacja, z której powstaje raport; {@code date} zapisuje dzień poprzedniej. */
    private record Source(UUID id, boolean print, String title, LocalDate day, LocalDate previousDate,
            List<Part> parts, java.util.function.Consumer<LocalDate> date) {
    }

    private final StocktakeAnomalyRepository reports;
    private final StocktakeAnomalyCheckRepository checks;
    private final StocktakeRepository stocktakes;
    private final StocktakeImportRepository imports;
    private final StoreInventoryService inventories;
    private final NomenclatureRepository nomenclatures;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final AnomalyFactsLoader loader;
    private final AnomalyModel model;
    private final AnomalyReportPdf pdf;
    private final StocktakeAnomalyMapper mapper;
    private final HeavyQueries heavy;
    private final JsonMapper json;
    private final TransactionTemplate transaction;

    public StocktakeAnomalyService(StocktakeAnomalyRepository reports, StocktakeAnomalyCheckRepository checks,
            StocktakeRepository stocktakes, StocktakeImportRepository imports, StoreInventoryService inventories,
            NomenclatureRepository nomenclatures, StoreRepository stores, AppUserRepository users,
            AnomalyFactsLoader loader, AnomalyModel model, AnomalyReportPdf pdf, StocktakeAnomalyMapper mapper,
            HeavyQueries heavy, JsonMapper json, TransactionTemplate transaction) {
        this.reports = reports;
        this.checks = checks;
        this.stocktakes = stocktakes;
        this.imports = imports;
        this.inventories = inventories;
        this.nomenclatures = nomenclatures;
        this.stores = stores;
        this.users = users;
        this.loader = loader;
        this.model = model;
        this.pdf = pdf;
        this.mapper = mapper;
        this.heavy = heavy;
        this.json = json;
        this.transaction = transaction;
    }

    @Transactional(readOnly = true)
    public AnomalyDtos.Overview overview(UUID storeId, UUID sourceId) {
        Source source = source(storeId, sourceId);
        Map<String, StocktakeAnomalyReport> latest = latest(sourceId);
        Map<String, String> names = names(storeId);
        List<AnomalyDtos.Scope> scopes = source.parts().stream().map(part -> {
            StocktakeAnomalyReport report = latest.get(part.regions());
            BigDecimal value = part.articles().stream().map(article -> BigDecimal.valueOf(article.value()))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            return new AnomalyDtos.Scope(part.regions(), name(part.regions(), names), part.articles().size(), value,
                    part.counted(), part.total(), part.blocked(), report == null ? null
                            : mapper.toLatest(report, outdated(report, source, part)));
        }).toList();
        return new AnomalyDtos.Overview(model.available(), source.day(), source.previousDate(),
                source.previousDate() != null ? null : reports.findPreviousDay(storeId, source.day()), scopes);
    }

    @Transactional(readOnly = true)
    public AnomalyDtos.Details report(UUID storeId, UUID sourceId, UUID reportId) {
        StocktakeAnomalyReport report = find(storeId, sourceId, reportId);
        return new AnomalyDtos.Details(report.getId(), report.getRegions(), report.getStatus(), report.getError(),
                content(report), checks.findBySourceIdAndUndoneAtIsNull(sourceId).stream().map(mapper::toCheck)
                        .toList());
    }

    /** Zmiana dnia uruchamia raporty wydruków działów, które czekały tylko na niego. */
    @Transactional
    public void setPreviousDate(UUID storeId, UUID sourceId, LocalDate date, UUID userId) {
        Source source = source(storeId, sourceId);
        if (!date.isBefore(source.day())) {
            throw ApiException.badRequest("Poprzednia inwentaryzacja musi być wcześniej niż ta");
        }
        if (date.isBefore(source.day().minusYears(LONGEST_YEARS))) {
            throw ApiException.badRequest("Ta data jest za dawno. Sprawdź rok.");
        }
        source.date().accept(date);
        startPrints(storeId, sourceId, null, userId);
    }

    /** Po wgraniu wydruku: raport jego działów, gdy wiadomo, kiedy była poprzednia inwentaryzacja. */
    @Transactional
    public void startAfterImport(UUID storeId, StocktakeImport saved, UUID userId) {
        if (saved.getRegions().isEmpty() || saved.getRegions().size() > PRINT_REGIONS) {
            return;
        }
        Stocktake stocktake = saved.getStocktake();
        if (stocktake.getPreviousDate() == null) {
            stocktake.setPreviousDate(reports.findPreviousDay(storeId, stocktake.getStocktakeDate()));
        }
        startPrints(storeId, stocktake.getId(), String.join(",", saved.getRegions()), userId);
    }

    private void startPrints(UUID storeId, UUID sourceId, String regions, UUID userId) {
        Source source = source(storeId, sourceId);
        if (!source.print() || source.previousDate() == null || !model.available()) {
            return;
        }
        Set<String> printed = printed(imports.findByStocktake_IdOrderByImportedAtDesc(sourceId));
        source.parts().stream()
                .filter(part -> printed.contains(part.regions()) && part.blocked() == null
                        && !part.articles().isEmpty() && (regions == null || regions.equals(part.regions())))
                .forEach(part -> start(storeId, source, part, userId));
    }

    @Transactional
    public void start(UUID storeId, UUID sourceId, String regions, UUID userId) {
        Source source = source(storeId, sourceId);
        Part part = source.parts().stream().filter(one -> one.regions().equals(regions)).findFirst()
                .orElseThrow(() -> ApiException.notFound("Tego działu nie ma już w inwentaryzacji. Odśwież stronę."));
        if (!model.available()) {
            throw ApiException.conflict("Model AI nie jest skonfigurowany, więc raport nie powstanie.");
        }
        if (part.blocked() != null) {
            throw ApiException.conflict(switch (part.blocked()) {
                case PRODUCTION -> "Mięsa, drobiu i garmażu nie sprawdzamy: ich stany zmienia nierozliczona produkcja.";
                case NOT_COUNTED -> "Policz co najmniej " + COUNTED_PERCENT + "% artykułów tego działu.";
                case NOT_FROZEN -> "Stany tej inwentaryzacji nie są jeszcze zatrzymane.";
            });
        }
        if (source.previousDate() == null) {
            throw ApiException.conflict("Najpierw podaj dzień poprzedniej inwentaryzacji.");
        }
        if (part.articles().isEmpty()) {
            throw ApiException.conflict("Ten dział nie ma różnic.");
        }
        start(storeId, source, part, userId);
    }

    /** Ten sam raport z tych samych danych nie powstaje drugi raz. */
    private void start(UUID storeId, Source source, Part part, UUID userId) {
        reports.lock(LOCK_PREFIX + source.id());
        StocktakeAnomalyReport current = latest(source.id()).get(part.regions());
        if (current != null && (current.getStatus() == AnomalyReportStatus.RUNNING
                || current.getStatus() == AnomalyReportStatus.DONE && !outdated(current, source, part))) {
            return;
        }
        StocktakeAnomalyReport report = reports.saveAndFlush(new StocktakeAnomalyReport(storeId,
                source.print() ? source.id() : null, source.print() ? null : source.id(), part.regions(),
                source.previousDate(), hash(part.articles()), userId == null ? null : users.getReferenceById(userId)));
        String title = source.title() + ", " + name(part.regions(), names(storeId));
        UUID reportId = report.getId();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                Thread.ofVirtual().name("stocktake-anomalies").start(() -> create(reportId, storeId, title,
                        source.day(), source.previousDate(), part.articles(), userId));
            }
        });
    }

    private void create(UUID reportId, UUID storeId, String title, LocalDate day, LocalDate previous,
            List<Article> articles, UUID userId) {
        long started = System.nanoTime();
        String content;
        try {
            AnomalyFacts facts = heavy.run(() -> transaction.execute(
                    status -> loader.load(storeId, title, day, previous, articles)));
            AnomalyAnalyzer.Analysis analysis = AnomalyAnalyzer.analyze(facts);
            log.debug("Fakty raportu anomalii {}:\n{}", reportId, analysis.text());
            AnomalyModel.Answer answer = AiUsageMeter.call(AiUsageMeter.scope(storeId, userId),
                    () -> model.describe(analysis.text()));
            content = json.writeValueAsString(AnomalyReportBuilder.build(facts, analysis, answer));
        } catch (GeminiJsonClient.Unavailable e) {
            log.warn("Raport anomalii {}: {}", reportId, e.getMessage());
            update(reportId, report -> report.fail(e.getMessage() + ". Spróbuj ponownie za chwilę."));
            return;
        } catch (Exception e) {
            log.error("Nie udało się utworzyć raportu anomalii {}", reportId, e);
            update(reportId, report -> report.fail("Nie udało się utworzyć raportu. Spróbuj ponownie."));
            return;
        }
        update(reportId, report -> report.finish(content));
        log.info("Raport anomalii {}: {} artykułów, {} s", reportId, articles.size(),
                (System.nanoTime() - started) / 1_000_000_000);
    }

    private void update(UUID reportId, java.util.function.Consumer<StocktakeAnomalyReport> change) {
        transaction.executeWithoutResult(status -> change.accept(reports.findById(reportId).orElseThrow()));
    }

    @Transactional
    public void check(UUID storeId, UUID sourceId, AnomalyDtos.CheckRequest request, UUID userId) {
        requireSource(storeId, sourceId);
        reports.lock(LOCK_PREFIX + sourceId);
        var current = checks.findBySourceIdAndItemKeyAndUndoneAtIsNull(sourceId, request.key());
        if (request.checked() && current.isEmpty()) {
            checks.save(new StocktakeAnomalyCheck(sourceId, request.key(), users.getReferenceById(userId)));
        } else if (!request.checked()) {
            current.ifPresent(check -> check.undo(users.getReferenceById(userId)));
        }
    }

    @Transactional(readOnly = true)
    public byte[] pdf(UUID storeId, UUID sourceId, UUID reportId, String printedBy) {
        StocktakeAnomalyReport report = find(storeId, sourceId, reportId);
        AnomalyReport content = content(report);
        if (content == null) {
            throw ApiException.conflict("Ten raport nie jest jeszcze gotowy");
        }
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        Source source = source(storeId, sourceId);
        return pdf.pdf(new AnomalyReportPdf.Sheet(store.getNumber() + " " + store.getName(), source.title(),
                name(report.getRegions(), names(storeId)), source.day(), report.getPreviousDate(),
                report.getCreatedAt(), content, checks.findBySourceIdAndUndoneAtIsNull(sourceId).stream()
                        .map(StocktakeAnomalyCheck::getItemKey).collect(Collectors.toSet()), printedBy));
    }

    // --- źródła ---

    private void requireSource(UUID storeId, UUID sourceId) {
        if (print(storeId, sourceId) == null && inventories.list(storeId).stream()
                .noneMatch(inventory -> inventory.id().equals(sourceId))) {
            throw ApiException.notFound("Nie znaleziono inwentaryzacji");
        }
    }

    private Stocktake print(UUID storeId, UUID sourceId) {
        return stocktakes.findByIdAndStore_Id(sourceId, storeId).filter(found -> !found.isDeleted()).orElse(null);
    }

    private Source source(UUID storeId, UUID sourceId) {
        Stocktake print = print(storeId, sourceId);
        if (print != null) {
            return new Source(sourceId, true, "Inwentaryzacja nr " + print.getNumber(), print.getStocktakeDate(),
                    print.getPreviousDate(), printParts(storeId, print), print::setPreviousDate);
        }
        StoreInventoryService.Compared compared = inventories.compared(storeId, sourceId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono inwentaryzacji"));
        StoreInventory inventory = compared.inventory();
        return new Source(sourceId, false, "Inwentaryzacja nr " + inventory.getNumber(), inventory.getStockDate(),
                inventory.getPreviousDate(), inventoryParts(compared), inventory::setPreviousDate);
    }

    /** Działy z wydruków i, gdy był wydruk całego sklepu, pozostałe rejony osobno. */
    private List<Part> printParts(UUID storeId, Stocktake stocktake) {
        List<StocktakeImport> printed = imports.findByStocktake_IdOrderByImportedAtDesc(stocktake.getId());
        Map<UUID, String> importRegions = new HashMap<>();
        printed.stream().filter(one -> !one.getRegions().isEmpty() && one.getRegions().size() <= PRINT_REGIONS)
                .forEach(one -> importRegions.put(one.getId(), String.join(",", one.getRegions())));
        Map<String, String> scopeOfRegion = new HashMap<>();
        printed(printed).forEach(scope -> List.of(scope.split(","))
                .forEach(region -> scopeOfRegion.putIfAbsent(region, scope)));

        Map<String, List<Article>> articles = new TreeMap<>();
        new TreeSet<>(scopeOfRegion.values()).forEach(scope -> articles.put(scope, new ArrayList<>()));
        LocalDate day = stocktake.getStocktakeDate();
        for (StocktakeRepository.Line line : stocktakes.findLines(stocktake.getId(), storeId, day, day)) {
            if (line.getResolved() || line.getDifferenceQuantity().signum() == 0) {
                continue;
            }
            // Artykuł, który od wydruku zmienił rejon w kartotece, zostaje w dziale wydruku.
            String scope = importRegions.get(line.getLastImportId());
            if (scope == null || !articles.containsKey(scope)) {
                scope = line.getRegionCode() == null ? null
                        : scopeOfRegion.getOrDefault(line.getRegionCode(), line.getRegionCode());
            }
            if (scope != null) {
                articles.computeIfAbsent(scope, key -> new ArrayList<>()).add(new Article(line.getItm8(),
                        line.getEan(), line.getName(), line.getBrand(), null, line.getRealQuantity().doubleValue(),
                        line.getTheoreticalQuantity().doubleValue(), line.getDifferenceQuantity().doubleValue(),
                        line.getDifferenceValue().doubleValue(), line.getArticleKind(), 0, true));
            }
        }
        return articles.entrySet().stream().map(entry -> new Part(entry.getKey(), sorted(entry.getValue()), null, null,
                production(entry.getKey()) ? Blocked.PRODUCTION : null)).toList();
    }

    /** Zestawy rejonów z wydruków działów, bez zachodzących na siebie: wygrywa nowszy. */
    private static Set<String> printed(List<StocktakeImport> imports) {
        Set<String> scopes = new TreeSet<>();
        Set<String> taken = new TreeSet<>();
        for (StocktakeImport one : imports) {
            List<String> regions = one.getRegions();
            if (regions.isEmpty() || regions.size() > PRINT_REGIONS || regions.stream().anyMatch(taken::contains)) {
                continue;
            }
            taken.addAll(regions);
            scopes.add(String.join(",", regions));
        }
        return scopes;
    }

    private static List<Part> inventoryParts(StoreInventoryService.Compared compared) {
        Map<String, List<InventoryComparison.Row>> regions = compared.rows().stream()
                .filter(row -> row.nomenclature() != null && row.nomenclature().length() >= REGION)
                .collect(Collectors.groupingBy(row -> row.nomenclature().substring(0, REGION), TreeMap::new,
                        Collectors.toList()));
        boolean frozen = compared.inventory().getSnapshot() != null;
        List<Part> parts = new ArrayList<>();
        regions.forEach((region, rows) -> {
            List<InventoryComparison.Row> stocked = rows.stream().filter(row -> row.stock().signum() != 0).toList();
            int counted = (int) stocked.stream().filter(row -> row.counted() != null).count();
            List<Article> articles = rows.stream()
                    .filter(row -> row.itm8() != null && row.difference().signum() != 0)
                    .map(row -> new Article(row.itm8(), row.ean(), row.name(), row.brand(), row.nomenclature(),
                            row.counted() == null ? 0 : row.counted().doubleValue(), row.stock().doubleValue(),
                            row.difference().doubleValue(),
                            row.differenceValue() == null ? 0 : row.differenceValue().doubleValue(), null, 0,
                            row.counted() != null)).toList();
            Blocked blocked = production(region) ? Blocked.PRODUCTION
                    : counted * 100 < stocked.size() * COUNTED_PERCENT ? Blocked.NOT_COUNTED
                    : !frozen ? Blocked.NOT_FROZEN : null;
            parts.add(new Part(region, sorted(articles), counted, stocked.size(), blocked));
        });
        return parts;
    }

    private static List<Article> sorted(List<Article> articles) {
        return articles.stream().sorted(Comparator.comparing(Article::itm8)).toList();
    }

    private static boolean production(String regions) {
        return StocktakeAnalyzer.PRODUCTION_REGIONS.containsAll(List.of(regions.split(",")));
    }

    // --- raporty ---

    private Map<String, StocktakeAnomalyReport> latest(UUID sourceId) {
        return reports.findBySource(sourceId).stream()
                .collect(Collectors.toMap(StocktakeAnomalyReport::getRegions, report -> report,
                        (newer, older) -> newer));
    }

    private static boolean outdated(StocktakeAnomalyReport report, Source source, Part part) {
        return !report.getPreviousDate().equals(source.previousDate())
                || !report.getArticlesHash().equals(hash(part.articles()));
    }

    private static String hash(List<Article> articles) {
        String text = articles.stream().map(article -> article.itm8() + ":" + article.counted() + ":" + article.stock()
                + ":" + article.scanned()).collect(Collectors.joining("\n"));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private StocktakeAnomalyReport find(UUID storeId, UUID sourceId, UUID reportId) {
        return reports.findById(reportId)
                .filter(report -> report.getStoreId().equals(storeId) && report.getSourceId().equals(sourceId))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono raportu"));
    }

    private AnomalyReport content(StocktakeAnomalyReport report) {
        return report.getContent() == null ? null : json.readValue(report.getContent(), AnomalyReport.class);
    }

    private Map<String, String> names(UUID storeId) {
        return nomenclatures.findAllByStore(storeId).stream().filter(item -> item.getCode().length() == REGION)
                .collect(Collectors.toMap(Nomenclature::getCode,
                        item -> item.getName().replaceFirst("^\\d+_", "").strip(), (first, second) -> first));
    }

    private static String name(String regions, Map<String, String> names) {
        return List.of(regions.split(",")).stream()
                .map(region -> (region + " " + names.getOrDefault(region, "")).strip())
                .collect(Collectors.joining(", "));
    }
}
