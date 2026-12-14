package com.intermanage.backend.sales.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.common.component.Percent;
import com.intermanage.backend.common.component.ReportPeriod;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.repository.DocumentImportRepository;
import com.intermanage.backend.document.repository.DocumentLineRepository;
import com.intermanage.backend.nomenclature.entity.Nomenclature;
import com.intermanage.backend.nomenclature.entity.NomenclatureLevel;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.sales.component.PeriodSummaryPdf;
import com.intermanage.backend.sales.component.RegionGroups;
import com.intermanage.backend.sales.dto.PeriodSummaryLevelResponse;
import com.intermanage.backend.sales.dto.PeriodSummaryResponse;
import com.intermanage.backend.sales.dto.PeriodSummaryResponse.Figures;
import com.intermanage.backend.sales.dto.PeriodSummaryResponse.Kind;
import com.intermanage.backend.sales.dto.PeriodSummaryResponse.Line;
import com.intermanage.backend.sales.dto.RegionBudgetResponse;
import com.intermanage.backend.sales.dto.RegionBudgetsRequest;
import com.intermanage.backend.sales.dto.SalesComparisonResponse.Level;
import com.intermanage.backend.sales.entity.RegionBudget;
import com.intermanage.backend.sales.mapper.SalesMapper;
import com.intermanage.backend.sales.repository.RegionBudgetRepository;
import com.intermanage.backend.sales.repository.SaleRepository;
import com.intermanage.backend.sales.repository.SalesImportRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Podsumowanie sprzedaży i strat za okres (następca arkusza "kombajn"): sprzedaż każdego rejonu nomenklatury
 * z zapisanej sprzedaży, straty z likwidacji (PL) z linii dokumentów wg nomenklatury linii, marża po stratach oraz budżet rejonu (docelowa marża i najwyższe straty) z ustawień sklepu.
 */
@Service
@Transactional(readOnly = true)
public class PeriodSummaryService {

    private static final String UNASSIGNED_NAME = "Bez nomenklatury";

    /** Kody rejonów numerycznie (01…99), pusty kod (bez nomenklatury) na końcu. */
    private static final Comparator<String> REGION_ORDER = Comparator.comparing(String::isEmpty)
            .thenComparing(Comparator.naturalOrder());

    private final SaleRepository sales;
    private final SalesImportRepository salesImports;
    private final DocumentLineRepository documentLines;
    private final DocumentImportRepository documentImports;
    private final NomenclatureRepository nomenclatures;
    private final RegionBudgetRepository budgets;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final SalesMapper salesMapper;
    private final PeriodSummaryPdf summaryPdf;

    public PeriodSummaryService(SaleRepository sales, SalesImportRepository salesImports,
            DocumentLineRepository documentLines, DocumentImportRepository documentImports,
            NomenclatureRepository nomenclatures, RegionBudgetRepository budgets, StoreRepository stores,
            AppUserRepository users, SalesMapper salesMapper, PeriodSummaryPdf summaryPdf) {
        this.salesMapper = salesMapper;
        this.summaryPdf = summaryPdf;
        this.sales = sales;
        this.salesImports = salesImports;
        this.documentLines = documentLines;
        this.documentImports = documentImports;
        this.nomenclatures = nomenclatures;
        this.budgets = budgets;
        this.stores = stores;
        this.users = users;
    }

    /** Wiersze rejonów od 01 do 99; rejony bez sprzedaży i strat są pomijane. */
    public PeriodSummaryResponse summary(UUID storeId, LocalDate from, LocalDate to) {
        ReportPeriod.check(from, to);
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));

        Map<String, Sums> byRegion = new HashMap<>();
        sales.tuneForReport();
        sales.sumByRegion(storeId, from, to).forEach(row -> byRegion.merge(row.getRegionCode(),
                new Sums(row.getSaleValueNet(), row.getSaleValueGross(), row.getCostValue(), row.getMarginValue(),
                        BigDecimal.ZERO), Sums::plus));
        // Likwidacje to wydania z magazynu, z wartością z minusem; strata to jej przeciwność.
        documentLines.sumByRegion(storeId, List.of(DocumentType.PL.name()), from, to)
                .forEach(row -> byRegion.merge(row.getRegionCode(), new Sums(BigDecimal.ZERO, BigDecimal.ZERO,
                        BigDecimal.ZERO, BigDecimal.ZERO, row.getPurchaseValue().negate()), Sums::plus));
        byRegion.keySet().removeAll(RegionGroups.EXCLUDED_FROM_REPORTS);
        byRegion.values().removeIf(Sums::empty);

        Map<String, String> names = regionNames(storeId);
        Map<String, RegionBudget> budgetByRegion = new HashMap<>();
        budgets.findByStoreIdOrderByRegionCode(storeId)
                .forEach(budget -> budgetByRegion.put(budget.getRegionCode(), budget));

        Sums total = byRegion.values().stream().reduce(Sums.ZERO, Sums::plus);
        // Rejony po kolei od 01 do 99, sprzedaż bez nomenklatury na końcu.
        List<Line> lines = byRegion.keySet().stream()
                .sorted(REGION_ORDER)
                .map(code -> {
                    RegionBudget budget = budgetByRegion.get(code);
                    return new Line(Kind.REGION, 0, code, code.isEmpty() ? UNASSIGNED_NAME : names.get(code),
                            figures(byRegion.get(code), total.saleGross()),
                            budget != null ? budget.getMarginPercent() : null,
                            budget != null ? budget.getMaxLossPercent() : null);
                })
                .toList();

        return new PeriodSummaryResponse(store.getNumber(), store.getName(), from, to,
                sales.findCoverage(storeId).getLastDate(), documentImports.findLastPeriodTo(storeId).orElse(null),
                salesImports.findLastReportGeneratedAt(storeId).orElse(null),
                documentImports.findNewestReportGeneratedAt(storeId).orElse(null),
                budgetByRegion.values().stream()
                        .anyMatch(budget -> budget.getMarginPercent() != null || budget.getMaxLossPercent() != null),
                lines, figures(total, total.saleGross()));
    }

    /**
     * Rozwinięty wiersz podsumowania, jak w porównaniu sprzedaży: kod rejonu daje rodziny, kod rodziny podrodziny,
     * kod podrodziny artykuły, a {@code unassigned} artykuły bez nomenklatury. Sprzedaż po podrodzinie artykułu
     * z kartoteki, straty po nomenklaturze linii likwidacji, jak w wierszach rejonów, więc pozycje sumują się do
     * rozwiniętego wiersza.
     */
    public PeriodSummaryLevelResponse children(UUID storeId, LocalDate from, LocalDate to, String parent,
            boolean unassigned) {
        ReportPeriod.check(from, to);
        String prefix = unassigned || parent == null ? "" : parent.strip();
        if (!unassigned && !prefix.matches("\\d{2}|\\d{4}|\\d{6}")) {
            throw ApiException.badRequest("Podaj kod rejonu, rodziny albo podrodziny");
        }
        boolean articles = unassigned || prefix.length() == 6;
        int codeLength = prefix.length() + 2;
        Function<String, String> groupOf = code -> code == null || code.length() < codeLength ? code
                : code.substring(0, codeLength);

        Map<String, Sums> sums = new HashMap<>();
        Map<String, ArticleDetails> details = new HashMap<>();
        sales.tuneForReport();
        List<SaleRepository.ArticleSales> sold = unassigned ? sales.sumUnassignedArticles(storeId, from, to)
                : sales.sumGroupArticles(storeId, from, to, prefix);
        for (SaleRepository.ArticleSales row : sold) {
            String key = articles ? row.getItm8() : groupOf.apply(row.getSubfamilyCode());
            sums.merge(key, new Sums(row.getSaleValueNet(), row.getSaleValueGross(), row.getCostValue(),
                    row.getMarginValue(), BigDecimal.ZERO), Sums::plus);
            details.putIfAbsent(key, new ArticleDetails(row.getName(), row.getEan(), row.getBrand()));
        }
        // Likwidacje to wydania z magazynu, z wartością z minusem; strata to jej przeciwność.
        for (DocumentLineRepository.ArticleValue row : documentLines.sumGroupArticles(storeId,
                DocumentType.PL.name(), prefix, unassigned, from, to)) {
            String key = articles ? row.getItm8() : groupOf.apply(row.getNomenclatureCode());
            sums.merge(key, new Sums(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    row.getPurchaseValue().negate()), Sums::plus);
            details.putIfAbsent(key, new ArticleDetails(row.getName(), row.getEan(), row.getBrand()));
        }
        sums.values().removeIf(Sums::empty);

        Map<String, String> names = new HashMap<>();
        if (!articles) {
            nomenclatures.findByStoreIdAndCodeIn(storeId, sums.keySet())
                    .forEach(item -> names.put(item.getCode(), item.getName().replaceFirst("^\\d+_", "").strip()));
        }
        // Artykuły od najlepiej sprzedających się (potem od największych strat), pozycje nomenklatury kodami.
        Comparator<Map.Entry<String, Sums>> order = articles
                ? Comparator.<Map.Entry<String, Sums>, BigDecimal>comparing(entry -> entry.getValue().saleGross())
                        .thenComparing(entry -> entry.getValue().loss()).reversed()
                        .thenComparing(Map.Entry::getKey)
                : Map.Entry.comparingByKey();
        List<PeriodSummaryLevelResponse.Row> rows = sums.entrySet().stream()
                .sorted(order)
                .map(entry -> {
                    ArticleDetails article = details.get(entry.getKey());
                    return articles
                            ? new PeriodSummaryLevelResponse.Row(entry.getKey(), article.name(), article.ean(),
                                    article.brand(), figures(entry.getValue(), BigDecimal.ZERO))
                            : new PeriodSummaryLevelResponse.Row(entry.getKey(), names.get(entry.getKey()), null,
                                    null, figures(entry.getValue(), BigDecimal.ZERO));
                })
                .toList();
        return new PeriodSummaryLevelResponse(
                articles ? Level.PRODUCT : codeLength == 4 ? Level.FAMILY : Level.SUBFAMILY, rows);
    }

    private record ArticleDetails(String name, String ean, String brand) {
    }

    private static final int YEAR_AGO_DAYS = 364;

    /** Wydruk podsumowania (PDF, A4 poziomo) z kafelkami porównanymi do tego samego okresu rok temu. */
    public ExportFile pdf(UUID storeId, LocalDate from, LocalDate to, UUID userId) {
        PeriodSummaryResponse summary = summary(storeId, from, to);
        // Ten sam okres rok temu w te same dni tygodnia (52 tygodnie), jak kafelki na stronie.
        PeriodSummaryResponse yearAgo = summary(storeId, from.minusDays(YEAR_AGO_DAYS), to.minusDays(YEAR_AGO_DAYS));
        String printedBy = userId != null ? users.findById(userId).map(AppUser::getDisplayName).orElse(null) : null;
        return new ExportFile("podsumowanie-" + summary.storeNumber() + "-" + from + "-" + to + ".pdf",
                "application/pdf", summaryPdf.pdf(summary, yearAgo, printedBy));
    }

    public record ExportFile(String fileName, String contentType, byte[] content) {
    }

    /** Budżety wszystkich rejonów z nomenklatury sklepu i zapisanych, po kolei od 01 do 99. */
    public List<RegionBudgetResponse> budgets(UUID storeId) {
        Map<String, String> names = regionNames(storeId);
        Map<String, RegionBudget> saved = new HashMap<>();
        budgets.findByStoreIdOrderByRegionCode(storeId).forEach(budget -> saved.put(budget.getRegionCode(), budget));
        return Stream.concat(names.keySet().stream(), saved.keySet().stream())
                .distinct()
                .sorted(REGION_ORDER)
                .map(code -> salesMapper.toBudget(code, names.get(code), saved.get(code)))
                .toList();
    }

    /** Zapisuje budżety podanych rejonów (pusta wartość czyści); pozostałe zostają bez zmian. */
    @Transactional
    public List<RegionBudgetResponse> saveBudgets(UUID storeId, RegionBudgetsRequest request, UUID userId) {
        Map<String, RegionBudget> saved = new HashMap<>();
        budgets.findByStoreIdOrderByRegionCode(storeId).forEach(budget -> saved.put(budget.getRegionCode(), budget));
        Store store = stores.getReferenceById(storeId);
        for (RegionBudgetsRequest.Item item : request.budgets()) {
            RegionBudget budget = saved.get(item.regionCode());
            if (budget == null) {
                if (item.marginPercent() == null && item.maxLossPercent() == null) {
                    continue;
                }
                budget = new RegionBudget(store, item.regionCode());
                saved.put(item.regionCode(), budget);
            }
            if (budget.update(item.marginPercent(), item.maxLossPercent(),
                    userId != null ? users.getReferenceById(userId) : null)) {
                budgets.save(budget);
            }
        }
        budgets.flush();
        return budgets(storeId);
    }

    /** Nazwy rejonów z nomenklatury sklepu, bez kodu z przodu ("14_OWOCE/WARZYWA" → "OWOCE/WARZYWA"). */
    public Map<String, String> regionNames(UUID storeId) {
        Map<String, String> names = new HashMap<>();
        for (Nomenclature region : nomenclatures.findByStoreIdAndLevelOrderByCode(storeId, NomenclatureLevel.REGION)) {
            names.put(region.getCode(), region.getName().replaceFirst("^\\d+_", "").strip());
        }
        return names;
    }

    /** Liczby wiersza; udział w sprzedaży sklepu pusty, gdy {@code storeGross} = 0. */
    private static Figures figures(Sums sums, BigDecimal storeGross) {
        BigDecimal afterLosses = sums.margin().subtract(sums.loss());
        return new Figures(sums.saleNet(), sums.saleGross(), sums.cost(), sums.margin(),
                Percent.of(sums.margin(), sums.saleGross()), sums.loss(), Percent.of(sums.loss(), sums.saleGross()),
                afterLosses, Percent.of(afterLosses, sums.saleGross()), Percent.of(sums.saleGross(), storeGross));
    }

    private record Sums(BigDecimal saleNet, BigDecimal saleGross, BigDecimal cost, BigDecimal margin,
            BigDecimal loss) {

        static final Sums ZERO = new Sums(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO);

        Sums plus(Sums other) {
            return new Sums(saleNet.add(other.saleNet), saleGross.add(other.saleGross), cost.add(other.cost),
                    margin.add(other.margin), loss.add(other.loss));
        }

        boolean empty() {
            return saleNet.signum() == 0 && saleGross.signum() == 0 && cost.signum() == 0 && margin.signum() == 0
                    && loss.signum() == 0;
        }
    }
}
