package com.intermanage.backend.sales.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.common.component.Percent;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.entity.GratisKind;
import com.intermanage.backend.document.repository.DocumentGratisRepository;
import com.intermanage.backend.document.repository.DocumentGratisRepository.RegionGratis;
import com.intermanage.backend.document.repository.DocumentGratisRepository.StoreValue;
import com.intermanage.backend.document.repository.DocumentImportRepository;
import com.intermanage.backend.document.repository.DocumentLineRepository;
import com.intermanage.backend.document.repository.DocumentLineRepository.StoreGross;
import com.intermanage.backend.sales.component.GratisReportPdf;
import com.intermanage.backend.sales.dto.GratisReportResponse;
import com.intermanage.backend.sales.dto.GratisReportResponse.Figures;
import com.intermanage.backend.sales.dto.GratisReportResponse.Gratis;
import com.intermanage.backend.sales.dto.GratisReportResponse.Region;
import com.intermanage.backend.sales.dto.GratisReportResponse.SupplierGratis;
import com.intermanage.backend.sales.dto.GratisReportResponse.Tile;
import com.intermanage.backend.sales.dto.GratisStoresResponse;
import com.intermanage.backend.sales.repository.SaleRepository;
import com.intermanage.backend.sales.service.PeriodSummaryService.ExportFile;
import com.intermanage.backend.store.dto.StoreSummary;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.store.service.StoreService;

/**
 * Raport przyjętych gratisów: przeniesienia stanów zarejestrowane jako gratis, po miesiącu gratisu (wybranym przy
 * rejestracji albo z daty dokumentu) i rejonie nomenklatury linii, osobno za handel / ekspozycję i za pokrycie strat.
 * Wartością jest sprzedaż brutto linii, a obok sprzedaż brutto rejonu w tym miesiącu i udział gratisu w niej.
 */
@Service
@Transactional(readOnly = true)
public class GratisReportService {

    /** Gratisy rejestrujemy od 2026 roku; wcześniejszych miesięcy raport nie pokazuje. */
    public static final YearMonth FIRST_MONTH = YearMonth.of(2026, 1);

    private static final Locale POLISH = Locale.of("pl", "PL");
    private static final String UNASSIGNED_NAME = "Bez nomenklatury";

    private final DocumentGratisRepository gratis;
    private final DocumentLineRepository lines;
    private final SaleRepository sales;
    private final DocumentImportRepository documentImports;
    private final StoreRepository stores;
    private final StoreService storeService;
    private final AppUserRepository users;
    private final PeriodSummaryService periodSummary;
    private final GratisReportPdf reportPdf;

    public GratisReportService(DocumentGratisRepository gratis, DocumentLineRepository lines, SaleRepository sales,
            DocumentImportRepository documentImports, StoreRepository stores, StoreService storeService,
            AppUserRepository users, PeriodSummaryService periodSummary, GratisReportPdf reportPdf) {
        this.gratis = gratis;
        this.lines = lines;
        this.sales = sales;
        this.documentImports = documentImports;
        this.stores = stores;
        this.storeService = storeService;
        this.users = users;
        this.periodSummary = periodSummary;
        this.reportPdf = reportPdf;
    }

    /** Kafelki miesięcy od {@code from} do {@code to}; przy kilku miesiącach także podsumowanie okresu. */
    public GratisReportResponse report(UUID storeId, YearMonth from, YearMonth to) {
        checkPeriod(from, to);
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        LocalDate first = from.atDay(1);
        LocalDate last = to.atEndOfMonth();

        Map<YearMonth, Map<String, Sums>> byMonth = new HashMap<>();
        List<RegionGratis> gratisRows = gratis.sumByRegionAndDocument(storeId, first, to.atDay(1));
        gratisRows.forEach(row -> byMonth.computeIfAbsent(YearMonth.from(row.getMonth()), month -> new HashMap<>())
                .merge(row.getRegionCode(), Sums.of(row.getKind(), row.getSaleValueGross()), Sums::plus));
        Map<YearMonth, List<RegionGratis>> rowsByMonth = gratisRows.stream()
                .collect(Collectors.groupingBy(row -> YearMonth.from(row.getMonth())));
        Map<YearMonth, Map<String, BigDecimal>> salesByMonth = new HashMap<>();
        sales.tuneForReport();
        sales.sumGrossByMonthAndRegion(storeId, first, last).forEach(row -> salesByMonth
                .computeIfAbsent(YearMonth.from(row.getMonth()), month -> new HashMap<>())
                .merge(row.getRegionCode(), row.getSaleValueGross(), BigDecimal::add));
        // Straty do porównania z gratisami za ich pokrycie: likwidacje w cenach sprzedaży brutto, jak wartość gratisu.
        Map<YearMonth, Map<String, BigDecimal>> liquidationsByMonth = new HashMap<>();
        lines.sumGrossByMonthAndRegion(storeId, DocumentType.PL.name(), first, last).forEach(row -> liquidationsByMonth
                .computeIfAbsent(YearMonth.from(row.getMonth()), month -> new HashMap<>())
                .merge(row.getRegionCode(), row.getSaleValueGross(), BigDecimal::add));
        Map<YearMonth, Long> documentsByMonth = new HashMap<>();
        gratis.countByMonth(storeId, first, to.atDay(1))
                .forEach(row -> documentsByMonth.put(YearMonth.from(row.getMonth()), row.getDocumentCount()));

        Map<String, String> names = periodSummary.regionNames(storeId);
        List<Tile> months = new ArrayList<>();
        Map<String, Sums> periodRegions = new HashMap<>();
        Map<String, BigDecimal> periodSales = new HashMap<>();
        Map<String, BigDecimal> periodLiquidations = new HashMap<>();
        long periodDocuments = 0;
        for (YearMonth month = from; !month.isAfter(to); month = month.plusMonths(1)) {
            Map<String, Sums> regions = byMonth.getOrDefault(month, Map.of());
            Map<String, BigDecimal> regionSales = salesByMonth.getOrDefault(month, Map.of());
            Map<String, BigDecimal> regionLiquidations = liquidationsByMonth.getOrDefault(month, Map.of());
            long documents = documentsByMonth.getOrDefault(month, 0L);
            months.add(tile(month, month, monthLabel(month), documents, regions, regionSales, regionLiquidations,
                    names, suppliersByRegion(rowsByMonth.getOrDefault(month, List.of()))));
            regions.forEach((code, sums) -> periodRegions.merge(code, sums, Sums::plus));
            regionSales.forEach((code, value) -> periodSales.merge(code, value, BigDecimal::add));
            regionLiquidations.forEach((code, value) -> periodLiquidations.merge(code, value, BigDecimal::add));
            periodDocuments += documents;
        }
        Tile summary = from.equals(to) ? null
                : tile(from, to, periodLabel(from, to), periodDocuments, periodRegions, periodSales,
                        periodLiquidations, names, suppliersByRegion(gratisRows));

        return new GratisReportResponse(store.getNumber(), store.getName(), from, to,
                sales.findCoverage(storeId).getLastDate(), documentImports.findLastPeriodTo(storeId).orElse(null),
                months, summary);
    }

    private static void checkPeriod(YearMonth from, YearMonth to) {
        if (from.isAfter(to)) {
            throw ApiException.badRequest("Miesiąc początkowy jest późniejszy niż końcowy");
        }
        if (from.isBefore(FIRST_MONTH)) {
            throw ApiException.badRequest("Raport obejmuje miesiące od stycznia 2026");
        }
        if (to.isAfter(YearMonth.now(StoreTime.ZONE))) {
            throw ApiException.badRequest("Raport nie może sięgać w przyszłe miesiące");
        }
    }

    /**
     * Sklepy konta, w których ma ono dostęp do Raportów, z sumą gratisów i strat za miesiące {@code from}..{@code to};
     * liczone tak samo jak wiersz Razem w raporcie sklepu.
     */
    public GratisStoresResponse storesReport(AppUserPrincipal principal, YearMonth from, YearMonth to) {
        checkPeriod(from, to);
        AppUser user = users.findById(principal.getId()).orElseThrow(() -> ApiException.forbidden("Brak dostępu"));
        List<StoreSummary> visible = storeService.accessibleStores(user).stream()
                .filter(store -> principal.forStore(store.id()).has("REPORT_GRATIS:VIEW")).toList();
        if (visible.isEmpty()) {
            return new GratisStoresResponse(from, to, List.of(), storeFigures(Sums.ZERO));
        }
        List<UUID> ids = visible.stream().map(StoreSummary::id).toList();
        Map<UUID, Sums> sums = new HashMap<>();
        Map<UUID, Long> documents = new HashMap<>();
        for (StoreValue row : gratis.sumByStore(ids, from.atDay(1), to.atDay(1))) {
            sums.merge(row.getStoreId(), Sums.of(row.getKind(), row.getSaleValueGross()), Sums::plus);
            documents.merge(row.getStoreId(), row.getDocumentCount(), Long::sum);
        }
        Map<UUID, BigDecimal> liquidations = lines
                .sumGrossByStore(ids, DocumentType.PL.name(), from.atDay(1), to.atEndOfMonth()).stream()
                .collect(Collectors.toMap(StoreGross::getStoreId, StoreGross::getSaleValueGross));
        Sums total = Sums.ZERO;
        List<GratisStoresResponse.StoreRow> rows = new ArrayList<>();
        for (StoreSummary store : visible) {
            Sums own = sums.getOrDefault(store.id(), Sums.ZERO)
                    .with(BigDecimal.ZERO, liquidations.getOrDefault(store.id(), BigDecimal.ZERO));
            total = total.plus(own);
            rows.add(new GratisStoresResponse.StoreRow(store.id(), store.number(), store.name(),
                    documents.getOrDefault(store.id(), 0L), storeFigures(own),
                    documentImports.findLastPeriodTo(store.id()).orElse(null)));
        }
        return new GratisStoresResponse(from, to, rows, storeFigures(total));
    }

    private static GratisStoresResponse.Figures storeFigures(Sums sums) {
        return new GratisStoresResponse.Figures(sums.trade(), sums.loss(), sums.liquidation(),
                Percent.of(sums.loss(), sums.liquidation()));
    }

    /** Wydruk raportu (PDF, A4 pionowo, kafelki po 4 albo 6 na stronie). */
    public ExportFile pdf(UUID storeId, YearMonth from, YearMonth to, UUID userId) {
        GratisReportResponse report = report(storeId, from, to);
        String printedBy = userId != null ? users.findById(userId).map(AppUser::getDisplayName).orElse(null) : null;
        return new ExportFile("gratisy-" + report.storeNumber() + "-" + from + (from.equals(to) ? "" : "-" + to)
                + ".pdf", "application/pdf", reportPdf.pdf(report, printedBy));
    }

    /**
     * Kafelek: rejony z gratisem (kodami, bez nomenklatury na końcu) i suma ze sprzedażą i likwidacjami całego
     * sklepu.
     */
    private static Tile tile(YearMonth from, YearMonth to, String label, long documents, Map<String, Sums> regions,
            Map<String, BigDecimal> regionSales, Map<String, BigDecimal> regionLiquidations,
            Map<String, String> names, Map<String, List<SupplierGratis>> suppliers) {
        List<Region> rows = regions.entrySet().stream()
                .filter(entry -> !entry.getValue().empty())
                .sorted(Map.Entry.<String, Sums>comparingByKey(
                        Comparator.comparing(String::isEmpty).thenComparing(Comparator.naturalOrder())))
                .map(entry -> new Region(entry.getKey(),
                        entry.getKey().isEmpty() ? UNASSIGNED_NAME : names.get(entry.getKey()),
                        figures(entry.getValue().with(regionSales.getOrDefault(entry.getKey(), BigDecimal.ZERO),
                                regionLiquidations.getOrDefault(entry.getKey(), BigDecimal.ZERO))),
                        suppliers.getOrDefault(entry.getKey(), List.of())))
                .toList();
        Sums total = regions.values().stream().reduce(Sums.ZERO, Sums::plus)
                .with(regionSales.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add),
                        regionLiquidations.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add));
        return new Tile(from, to, label, documents, rows, figures(total));
    }

    /** Od kogo są gratisy każdego rejonu: dostawcy od największej wartości, ich dokumenty od najnowszego. */
    private static Map<String, List<SupplierGratis>> suppliersByRegion(List<RegionGratis> rows) {
        return rows.stream().filter(row -> row.getSaleValueGross().signum() != 0)
                .collect(Collectors.groupingBy(RegionGratis::getRegionCode, Collectors.collectingAndThen(
                        Collectors.groupingBy(RegionGratis::getSupplierId),
                        bySupplier -> bySupplier.values().stream().map(GratisReportService::supplierGratis)
                                .sorted(Comparator.comparing(SupplierGratis::gratisValue).reversed()
                                        .thenComparing(SupplierGratis::name))
                                .toList())));
    }

    private static SupplierGratis supplierGratis(List<RegionGratis> rows) {
        RegionGratis first = rows.getFirst();
        Sums sums = rows.stream().map(row -> Sums.of(row.getKind(), row.getSaleValueGross()))
                .reduce(Sums.ZERO, Sums::plus);
        List<Gratis> documents = rows.stream()
                .sorted(Comparator.comparing(RegionGratis::getDocumentDate)
                        .thenComparing(RegionGratis::getDocumentNumber).reversed())
                .map(row -> new Gratis(row.getDocumentId(), row.getDocumentType(), row.getDocumentNumber(),
                        row.getDocumentDate(), GratisKind.valueOf(row.getKind()), row.getSaleValueGross()))
                .toList();
        return new SupplierGratis(first.getSupplierId(), first.getSupplierCode(), first.getSupplierName(),
                sums.trade(), sums.loss(), sums.trade().add(sums.loss()), documents);
    }

    private static Figures figures(Sums sums) {
        BigDecimal gratisValue = sums.trade().add(sums.loss());
        return new Figures(sums.trade(), sums.loss(), gratisValue, sums.sales(),
                Percent.of(gratisValue, sums.sales()), sums.liquidation(), Percent.of(sums.loss(), sums.liquidation()));
    }

    /** "Październik 2026" */
    static String monthLabel(YearMonth month) {
        String name = month.getMonth().getDisplayName(TextStyle.FULL_STANDALONE, POLISH);
        return Character.toUpperCase(name.charAt(0)) + name.substring(1) + " " + month.getYear();
    }

    /** "Rok 2026" dla pełnego roku albo jego początku do bieżącego miesiąca, inaczej "Styczeń – marzec 2026". */
    static String periodLabel(YearMonth from, YearMonth to) {
        if (from.getYear() == to.getYear() && from.getMonthValue() == 1
                && (to.getMonthValue() == 12 || to.equals(YearMonth.now(StoreTime.ZONE)))) {
            return "Rok " + from.getYear();
        }
        String start = monthLabel(from);
        String end = to.getMonth().getDisplayName(TextStyle.FULL_STANDALONE, POLISH) + " " + to.getYear();
        return (from.getYear() == to.getYear() ? start.substring(0, start.length() - 5) : start) + " – " + end;
    }

    private record Sums(BigDecimal trade, BigDecimal loss, BigDecimal sales, BigDecimal liquidation) {

        static final Sums ZERO = new Sums(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

        /** Wartość jednego rodzaju gratisu ({@link GratisKind}). */
        static Sums of(String kind, BigDecimal value) {
            return GratisKind.valueOf(kind) == GratisKind.LOSSES
                    ? new Sums(BigDecimal.ZERO, value, BigDecimal.ZERO, BigDecimal.ZERO)
                    : new Sums(value, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        }

        Sums plus(Sums other) {
            return new Sums(trade.add(other.trade), loss.add(other.loss), sales.add(other.sales),
                    liquidation.add(other.liquidation));
        }

        Sums with(BigDecimal sales, BigDecimal liquidation) {
            return new Sums(trade, loss, sales, liquidation);
        }

        boolean empty() {
            return trade.signum() == 0 && loss.signum() == 0;
        }
    }
}
