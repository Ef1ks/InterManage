package com.intermanage.backend.sales.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.nomenclature.dto.NomenclatureOption;
import com.intermanage.backend.pricecheck.entity.CadencierImport;
import com.intermanage.backend.pricecheck.repository.CadencierImportRepository;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductImportRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.product.repository.ProductSearch;
import com.intermanage.backend.sales.component.ZeroStockPdf;
import com.intermanage.backend.sales.dto.PlacedOrderImportResponse;
import com.intermanage.backend.sales.dto.ZeroStockOrderFilter;
import com.intermanage.backend.sales.dto.ZeroStockReport;
import com.intermanage.backend.sales.dto.ZeroStockReport.Group;
import com.intermanage.backend.sales.entity.ArticleExclusionReport;
import com.intermanage.backend.sales.mapper.SalesMapper;
import com.intermanage.backend.sales.service.PeriodSummaryService.ExportFile;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Raport zerówek: artykuły z bieżącej listy cadencier, aktywne w kartotece, ze stanem 0 (albo bez stanu), w wybranych
 * rejonach, rodzinach i podrodzinach. Ujemny stan nie jest zerówką: to błąd stanu, a towar zwykle leży na półce.
 */
@Service
@Transactional(readOnly = true)
public class ZeroStockService {

    private static final Sort NOMENCLATURE_ORDER = Sort.by("subfamilyCode", "name", "itm8");
    private static final int FAMILY_CODE_LENGTH = 4;
    private static final int REGION_CODE_LENGTH = 2;
    private static final Map<ZeroStockOrderFilter, String> FILE_LABELS = Map.of(ZeroStockOrderFilter.ALL, "",
            ZeroStockOrderFilter.NOT_ORDERED, "bez-zamowienia-", ZeroStockOrderFilter.ORDERED, "zamowione-");

    private final ProductRepository products;
    private final ProductImportRepository productImports;
    private final CadencierImportRepository cadencierImports;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final SalesReportService salesReports;
    private final SalesMapper mapper;
    private final ZeroStockPdf reportPdf;
    private final ReportArticleExclusionService exclusions;
    private final PlacedOrderService placedOrders;

    public ZeroStockService(ProductRepository products, ProductImportRepository productImports,
            CadencierImportRepository cadencierImports, StoreRepository stores, AppUserRepository users,
            SalesReportService salesReports, SalesMapper mapper, ZeroStockPdf reportPdf,
            ReportArticleExclusionService exclusions, PlacedOrderService placedOrders) {
        this.placedOrders = placedOrders;
        this.exclusions = exclusions;
        this.products = products;
        this.productImports = productImports;
        this.cadencierImports = cadencierImports;
        this.stores = stores;
        this.users = users;
        this.salesReports = salesReports;
        this.mapper = mapper;
        this.reportPdf = reportPdf;
    }

    public ZeroStockReport report(UUID storeId, List<String> nomenclatures) {
        return report(storeId, nomenclatures, ZeroStockOrderFilter.ALL);
    }

    private ZeroStockReport report(UUID storeId, List<String> nomenclatures, ZeroStockOrderFilter orders) {
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        Map<String, NomenclatureOption> options = options(storeId);
        // Zablokowane artykuły nie trafiają do zerówek (lista w raporcie, do przywrócenia).
        Set<String> blocked = nomenclatures.isEmpty() ? Set.of()
                : exclusions.excludedItm8s(storeId, ArticleExclusionReport.ZERO_STOCK);
        List<Product> articles = nomenclatures.isEmpty() ? List.of() : products.findAll(
                ProductSearch.activeInStore(storeId)
                        .and(ProductSearch.inCadencier(storeId, true))
                        .and(ProductSearch.withStock("ZERO", null, null))
                        .and(ProductSearch.inNomenclatures(nomenclatures)),
                NOMENCLATURE_ORDER).stream().filter(article -> !blocked.contains(article.getItm8())).toList();

        Map<String, List<ZeroStockReport.Item>> families = new LinkedHashMap<>();
        PlacedOrderService.Ordered ordered = placedOrders.ordered(storeId);
        for (Product article : articles) {
            BigDecimal orderedQuantity = ordered.quantity(article.getItm8(), article.getEan());
            if (orders != ZeroStockOrderFilter.ALL
                    && (orders == ZeroStockOrderFilter.ORDERED) != (orderedQuantity != null)) {
                continue;
            }
            families.computeIfAbsent(article.getSubfamilyCode().substring(0, FAMILY_CODE_LENGTH), code -> new ArrayList<>())
                    .add(mapper.toZeroStockItem(article, orderedQuantity));
        }
        List<Group> groups = families.entrySet().stream()
                .map(family -> new Group(family.getKey(), name(options, family.getKey()), family.getValue()))
                .toList();

        LocalDateTime stockGeneratedAt = productImports.findNewestReportGeneratedAt(storeId).orElse(null);
        LocalDateTime cadencierGeneratedAt = cadencierImports.findNewest(storeId)
                .map(CadencierImport::getReportGeneratedAt).orElse(null);
        return new ZeroStockReport(store.getNumber(), store.getName(), stockGeneratedAt, cadencierGeneratedAt,
                nomenclatures.stream().map(options::get).filter(option -> option != null).toList(),
                itemCount(groups), groups);
    }

    /** {@code separateRegions}: każdy rejon (dział) od nowej kartki, z własnym nagłówkiem i liczbą artykułów. */
    public ExportFile pdf(UUID storeId, List<String> nomenclatures, ZeroStockOrderFilter orders,
            boolean separateRegions, UUID userId) {
        ZeroStockReport report = report(storeId, nomenclatures, orders);
        PlacedOrderImportResponse orderImport = placedOrders.current(storeId).orElse(null);
        List<ZeroStockReport> parts = separateRegions ? byRegion(storeId, report) : List.of(report);
        String printedBy = userId != null ? users.findById(userId).map(AppUser::getDisplayName).orElse(null) : null;
        return new ExportFile("zerowki-" + FILE_LABELS.get(orders) + report.storeNumber() + ".pdf", "application/pdf",
                reportPdf.pdf(parts, orders, orderImport, printedBy));
    }

    /** Części raportu po rejonach; rejon bez zerówek nie dostaje kartki. */
    private List<ZeroStockReport> byRegion(UUID storeId, ZeroStockReport report) {
        Map<String, List<Group>> regions = report.groups().stream().collect(Collectors.groupingBy(
                group -> group.code().substring(0, REGION_CODE_LENGTH), LinkedHashMap::new, Collectors.toList()));
        if (regions.isEmpty()) {
            return List.of(report);
        }
        Map<String, NomenclatureOption> options = options(storeId);
        return regions.entrySet().stream().map(region -> {
            // W nagłówku cały wybrany rejon albo wybrane z niego rodziny i podrodziny.
            List<NomenclatureOption> selection = report.selection().stream()
                    .filter(selected -> selected.code().startsWith(region.getKey())).toList();
            NomenclatureOption option = options.get(region.getKey());
            return new ZeroStockReport(report.storeNumber(), report.storeName(), report.stockReportGeneratedAt(),
                    report.cadencierGeneratedAt(), selection.isEmpty() && option != null ? List.of(option) : selection,
                    itemCount(region.getValue()), region.getValue());
        }).toList();
    }

    private static int itemCount(List<Group> groups) {
        return groups.stream().mapToInt(group -> group.items().size()).sum();
    }

    private Map<String, NomenclatureOption> options(UUID storeId) {
        return salesReports.nomenclatures(storeId).stream()
                .collect(Collectors.toMap(NomenclatureOption::code, Function.identity()));
    }

    /** Artykuł może mieć kod spoza wgranej nomenklatury: wtedy zostaje sam kod. */
    private static String name(Map<String, NomenclatureOption> options, String code) {
        NomenclatureOption option = options.get(code);
        return option != null ? option.name() : null;
    }
}
