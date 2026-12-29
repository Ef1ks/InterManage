package com.intermanage.backend.sales.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.ReportPeriod;
import com.intermanage.backend.common.component.Percent;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.repository.DocumentLineRepository;
import com.intermanage.backend.document.repository.DocumentLineRepository.LastSupplier;
import com.intermanage.backend.nomenclature.entity.Nomenclature;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.promotion.service.PromotionReportService;
import com.intermanage.backend.product.dto.ArticleLinkSource;
import com.intermanage.backend.product.dto.ArticleLinks;
import com.intermanage.backend.product.service.ArticleStoreLinkService;
import com.intermanage.backend.sales.component.JoinedSales;
import com.intermanage.backend.sales.component.RegionGroups;
import com.intermanage.backend.sales.component.TopSalesPdf;
import com.intermanage.backend.sales.dto.TopSalesLevel;
import com.intermanage.backend.sales.dto.TopSalesMetric;
import com.intermanage.backend.sales.dto.TopSalesReport;
import com.intermanage.backend.sales.dto.TopSalesReport.Brand;
import com.intermanage.backend.sales.dto.TopSalesReport.Group;
import com.intermanage.backend.sales.dto.TopSalesReport.OtherStore;
import com.intermanage.backend.sales.dto.TopSalesReport.Partner;
import com.intermanage.backend.sales.dto.TopSalesReport.Row;
import com.intermanage.backend.sales.repository.SaleRepository;
import com.intermanage.backend.sales.repository.SaleRepository.ArticleSales;
import com.intermanage.backend.sales.service.PeriodSummaryService.ExportFile;
import com.intermanage.backend.supplier.repository.SupplierRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StorePartnerRepository;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Topy sprzedażowe: najlepsze artykuły okresu według ilości, marży zł albo marży % w każdej pozycji jednego poziomu
 * nomenklatury albo w całym sklepie, z porównaniem ze sklepami zaprzyjaźnionymi.
 * <p>
 * Top ilościowy pomija artykuły z promocji o marży do {@value #MAX_PROMOTION_MARGIN_PERCENT}%, bo taka ilość to efekt
 * ceny, a nie prawdziwy hit. Topy marży pomijają sprzedaż z zerowym kosztem FIFO: marża 100% jest wtedy fałszywa.
 * Żaden top nie liczy rejonów, które nie są towarem ({@link RegionGroups#isNotGoods}).
 * <p>
 * Filtr marki porównuje markę z kartoteki bez wielkości liter i nadmiarowych spacji. Filtr dostawcy bierze ostatniego
 * dostawcę artykułu z przyjęć PZ sklepu (dostawca z kartoteki bywa błędny), po kodzie dostawcy, w każdym sklepie.
 */
@Service
public class TopSalesService {

    static final int MAX_LIMIT = 1000;
    static final int MAX_PROMOTION_MARGIN_PERCENT = 10;
    /** Grupa całego sklepu w obliczeniach. */
    private static final String WHOLE_STORE = "*";
    private static final String UNASSIGNED = "";
    /** Paczka ITM8 w zapytaniu o ostatniego dostawcę (limit parametrów JDBC). */
    private static final int SUPPLIER_BATCH = 5000;
    /** Kod pozycji „Bez nomenklatury” w wyborze do wydruku. */
    public static final String UNASSIGNED_GROUP = "brak";

    private final SaleRepository sales;
    private final PromotionReportService promotions;
    private final NomenclatureRepository nomenclatures;
    private final StoreRepository stores;
    private final StorePartnerRepository partners;
    private final DocumentLineRepository lines;
    private final SupplierRepository supplierList;
    private final AppUserRepository users;
    private final TopSalesPdf reportPdf;
    private final ArticleStoreLinkService articleLinks;

    public TopSalesService(SaleRepository sales, PromotionReportService promotions,
            NomenclatureRepository nomenclatures, StoreRepository stores, StorePartnerRepository partners,
            DocumentLineRepository lines, SupplierRepository supplierList, AppUserRepository users,
            TopSalesPdf reportPdf, ArticleStoreLinkService articleLinks) {
        this.articleLinks = articleLinks;
        this.lines = lines;
        this.supplierList = supplierList;
        this.users = users;
        this.reportPdf = reportPdf;
        this.sales = sales;
        this.promotions = promotions;
        this.nomenclatures = nomenclatures;
        this.stores = stores;
        this.partners = partners;
    }

    @Transactional(readOnly = true)
    public List<Partner> partners(UUID storeId) {
        return partners.findActive(storeId).stream()
                .filter(pair -> pair.getAcceptedAt() != null)
                .map(pair -> pair.getStore().getId().equals(storeId) ? pair.getPartnerStore() : pair.getStore())
                .filter(Store::isActive)
                .sorted(Comparator.comparing(Store::getNumber))
                .map(store -> new Partner(store.getId(), store.getNumber(), store.getName()))
                .toList();
    }

    @Transactional(readOnly = true)
    public TopSalesReport report(UUID storeId, LocalDate from, LocalDate to, TopSalesMetric metric,
            TopSalesLevel level, int limit, BigDecimal minQuantity, List<String> filter, List<String> brands,
            List<String> suppliers, List<UUID> compareStores, UUID rankStore) {
        ReportPeriod.check(from, to);
        if (limit < 1 || limit > MAX_LIMIT) {
            throw ApiException.badRequest("Liczba wyników musi być od 1 do " + MAX_LIMIT);
        }
        Set<UUID> storeIds = new LinkedHashSet<>();
        storeIds.add(storeId);
        if (compareStores != null) {
            compareStores.stream().filter(id -> !partners.arePartners(storeId, id) && !id.equals(storeId)).findAny()
                    .ifPresent(id -> {
                        throw ApiException.forbidden("Porównać można tylko sklepy zaprzyjaźnione");
                    });
            storeIds.addAll(compareStores);
        }
        UUID ranked = rankStore == null ? storeId : rankStore;
        if (!storeIds.contains(ranked)) {
            throw ApiException.badRequest("Ranking może być tylko z porównywanego sklepu");
        }

        sales.tuneForReport();
        Filter chosen = new Filter(filter == null ? List.of() : filter,
                brands == null ? Set.of()
                        : brands.stream().map(TopSalesService::brandKey).filter(key -> !key.isEmpty())
                                .collect(Collectors.toSet()),
                suppliers == null ? Set.of()
                        : suppliers.stream().map(String::trim).filter(code -> !code.isEmpty())
                                .collect(Collectors.toSet()));
        Map<UUID, Standing> standings = new HashMap<>();
        for (UUID id : storeIds) {
            standings.put(id, standing(id, from, to, metric, level, minQuantity, chosen));
        }

        Map<UUID, Store> byId = stores.findAllById(storeIds).stream()
                .collect(Collectors.toMap(Store::getId, Function.identity()));
        List<TopSalesReport.Store> shown = new ArrayList<>();
        shown.add(summary(byId.get(ranked), standings.get(ranked)));
        storeIds.stream().filter(id -> !id.equals(ranked))
                .forEach(id -> shown.add(summary(byId.get(id), standings.get(id))));

        Map<String, String> names = nomenclatures.findAllByStore(ranked).stream()
                .collect(Collectors.toMap(Nomenclature::getCode, Nomenclature::getName));
        List<UUID> order = new ArrayList<>(List.of(ranked));
        storeIds.stream().filter(id -> !id.equals(ranked)).forEach(order::add);
        ArticleLinks links = articleLinks.between(order);
        JoinedSales join = new JoinedSales(order, links);
        List<Elsewhere> others = new ArrayList<>();
        for (int store = 1; store < order.size(); store++) {
            others.add(new Elsewhere(order.get(store), standings.get(order.get(store)).places(join, store)));
        }
        List<Group> groups = standings.get(ranked).groups.entrySet().stream()
                .map(entry -> group(entry.getKey(), entry.getValue(), names, limit, others, join, links, ranked))
                .toList();
        return new TopSalesReport(from, to, metric, level, limit, minQuantity, MAX_PROMOTION_MARGIN_PERCENT, ranked,
                shown, groups, standings.get(ranked).brands);
    }

    /**
     * Wydruk topów z tymi samymi filtrami co ekran. {@code printed}: kody pozycji nomenklatury do wydruku
     * ({@value #UNASSIGNED_GROUP} = bez nomenklatury), puste = wszystkie pozycje raportu.
     */
    @Transactional(readOnly = true)
    public ExportFile pdf(UUID storeId, LocalDate from, LocalDate to, TopSalesMetric metric, TopSalesLevel level,
            int limit, BigDecimal minQuantity, List<String> filter, List<String> brands, List<String> suppliers,
            List<UUID> compareStores, UUID rankStore, List<String> printed, UUID userId) {
        TopSalesReport report = report(storeId, from, to, metric, level, limit, minQuantity, filter, brands,
                suppliers, compareStores, rankStore);
        List<Group> groups = report.groups();
        if (printed != null && !printed.isEmpty() && level != TopSalesLevel.STORE) {
            Set<String> chosen = printed.stream()
                    .map(code -> UNASSIGNED_GROUP.equals(code) ? UNASSIGNED : code.trim())
                    .collect(Collectors.toSet());
            groups = groups.stream().filter(group -> chosen.contains(group.code())).toList();
        }
        if (groups.isEmpty()) {
            throw ApiException.badRequest("Brak artykułów do wydruku");
        }
        String printedBy = userId != null ? users.findById(userId).map(AppUser::getDisplayName).orElse(null) : null;
        String single = groups.size() == 1 ? groups.getFirst().code() : null;
        String fileName = "topy-" + report.stores().getFirst().number()
                + (single != null && !single.isEmpty() ? "-" + single : "") + ".pdf";
        return new ExportFile(fileName, "application/pdf",
                reportPdf.pdf(report, groups, filterNotes(report, filter, brands, suppliers), printedBy));
    }

    /** Opis filtrów do nagłówka wydruku. */
    private List<String> filterNotes(TopSalesReport report, List<String> filter, List<String> brands,
            List<String> suppliers) {
        List<String> notes = new ArrayList<>();
        notes.add("poziom: " + switch (report.level()) {
            case STORE -> "cały sklep";
            case REGION -> "rejon";
            case FAMILY -> "rodzina";
            case SUBFAMILY -> "podrodzina";
        });
        if (report.metric() == TopSalesMetric.MARGIN_PERCENT && report.minQuantity().signum() > 0) {
            notes.add("najmniejsza ilość "
                    + report.minQuantity().stripTrailingZeros().toPlainString().replace('.', ','));
        }
        if (filter != null && !filter.isEmpty()) {
            Map<String, String> names = nomenclatures.findAllByStore(report.rankStoreId()).stream()
                    .collect(Collectors.toMap(Nomenclature::getCode, Nomenclature::getName));
            notes.add("nomenklatura: " + filter.stream().distinct().sorted()
                    .map(code -> TopSalesPdf.spaced(code)
                            + (names.containsKey(code) ? " " + TopSalesPdf.nomenclatureName(names.get(code)) : ""))
                    .collect(Collectors.joining(", ")));
        }
        if (brands != null && !brands.isEmpty()) {
            notes.add("marka: " + brands.stream().map(TopSalesService::brandKey).distinct().sorted()
                    .collect(Collectors.joining(", ")));
        }
        if (suppliers != null && !suppliers.isEmpty()) {
            Map<String, String> names = new HashMap<>();
            supplierList.findByStore(report.rankStoreId()).stream().filter(supplier -> supplier.getCode() != null)
                    .forEach(supplier -> names.putIfAbsent(supplier.getCode().trim(), supplier.getName()));
            notes.add("dostawca: " + suppliers.stream().map(String::trim).distinct().sorted()
                    .map(code -> code + (names.containsKey(code) ? " " + names.get(code) : ""))
                    .collect(Collectors.joining(", ")));
        }
        if (report.stores().size() > 1) {
            notes.add("porównanie ze sklepami: " + report.stores().subList(1, report.stores().size()).stream()
                    .map(TopSalesReport.Store::number).collect(Collectors.joining(", ")));
        }
        return notes;
    }

    /** Ranking jednego sklepu: grupy w kolejności kodów (bez nomenklatury na końcu), artykuły od najlepszego. */
    private Standing standing(UUID storeId, LocalDate from, LocalDate to, TopSalesMetric metric, TopSalesLevel level,
            BigDecimal minQuantity, Filter filter) {
        List<ArticleSales> articles = sales.sumArticles(storeId, from, to).stream()
                .filter(article -> matches(article.getSubfamilyCode(), filter.nomenclatures())
                        && sold(article, metric, minQuantity))
                .toList();
        // Marki do wyboru liczą się przed filtrem marki i dostawcy, żeby wybór jednej nie chował pozostałych.
        Map<String, Integer> brandCounts = new TreeMap<>();
        articles.stream().map(article -> brandKey(article.getBrand())).filter(key -> !key.isEmpty())
                .forEach(key -> brandCounts.merge(key, 1, Integer::sum));
        List<Brand> brands = brandCounts.entrySet().stream()
                .map(entry -> new Brand(entry.getKey(), entry.getValue())).toList();
        Set<String> supplied = filter.suppliers().isEmpty() ? null : suppliedBy(storeId, articles, filter.suppliers());
        articles = articles.stream()
                .filter(article -> filter.brands().isEmpty() || filter.brands().contains(brandKey(article.getBrand())))
                .filter(article -> supplied == null || supplied.contains(article.getItm8()))
                .toList();
        Set<String> lowMargin = metric == TopSalesMetric.QUANTITY && !articles.isEmpty()
                ? promotions.lowMarginPromotionArticles(storeId, from, to, MAX_PROMOTION_MARGIN_PERCENT)
                : Set.of();

        Map<String, List<ArticleSales>> groups = new TreeMap<>(
                Comparator.comparing(String::isEmpty).thenComparing(Comparator.naturalOrder()));
        int promotionSkipped = 0;
        int noCostSkipped = 0;
        for (ArticleSales article : articles) {
            if (lowMargin.contains(article.getItm8())) {
                promotionSkipped++;
            } else if (metric != TopSalesMetric.QUANTITY && article.getCostValue().signum() <= 0) {
                noCostSkipped++;
            } else {
                groups.computeIfAbsent(groupOf(article, level), code -> new ArrayList<>()).add(article);
            }
        }
        Comparator<ArticleSales> best = Comparator.comparing((ArticleSales article) -> value(article, metric))
                .reversed().thenComparing(ArticleSales::getItm8);
        groups.values().forEach(group -> group.sort(best));
        return new Standing(groups, promotionSkipped, noCostSkipped, brands);
    }

    /** ITM8 artykułów, których ostatnie przyjęcie PZ w sklepie było od jednego z dostawców. */
    private Set<String> suppliedBy(UUID storeId, List<ArticleSales> articles, Set<String> supplierCodes) {
        List<String> itm8s = articles.stream().map(ArticleSales::getItm8).toList();
        Set<String> result = new HashSet<>();
        for (int start = 0; start < itm8s.size(); start += SUPPLIER_BATCH) {
            lines.findLastSuppliers(storeId, itm8s.subList(start, Math.min(itm8s.size(), start + SUPPLIER_BATCH)))
                    .stream()
                    .filter(last -> supplierCodes.contains(last.getSupplierCode().trim()))
                    .map(LastSupplier::getItm8)
                    .forEach(result::add);
        }
        return result;
    }

    /** Marka bez wielkości liter i nadmiarowych spacji; pusta, gdy jej nie ma. */
    public static String brandKey(String brand) {
        return brand == null ? "" : brand.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }

    private static boolean matches(String subfamilyCode, List<String> filter) {
        if (RegionGroups.isNotGoods(subfamilyCode)) {
            return false;
        }
        return filter.isEmpty() || (subfamilyCode != null && filter.stream().anyMatch(subfamilyCode::startsWith));
    }

    /** Zwroty (ilość do zera) nie są sprzedażą, a procentu nie ma bez sprzedaży brutto. */
    private static boolean sold(ArticleSales article, TopSalesMetric metric, BigDecimal minQuantity) {
        if (article.getQuantity().signum() <= 0) {
            return false;
        }
        return metric != TopSalesMetric.MARGIN_PERCENT || (article.getSaleValueGross().signum() > 0
                && article.getQuantity().compareTo(minQuantity) >= 0);
    }

    private static String groupOf(ArticleSales article, TopSalesLevel level) {
        if (level == TopSalesLevel.STORE) {
            return WHOLE_STORE;
        }
        String code = article.getSubfamilyCode();
        return code == null || code.length() < level.codeLength() ? UNASSIGNED : code.substring(0, level.codeLength());
    }

    private static BigDecimal value(ArticleSales article, TopSalesMetric metric) {
        return switch (metric) {
            case QUANTITY -> article.getQuantity();
            case MARGIN -> article.getMarginValue();
            case MARGIN_PERCENT -> Percent.of(article.getMarginValue(), article.getSaleValueGross());
        };
    }

    private static TopSalesReport.Store summary(Store store, Standing standing) {
        return new TopSalesReport.Store(store.getId(), store.getNumber(), store.getName(), standing.articleCount(),
                standing.promotionSkipped, standing.noCostSkipped);
    }

    private static Group group(String code, List<ArticleSales> articles, Map<String, String> names, int limit,
            List<Elsewhere> others, JoinedSales join, ArticleLinks links, UUID ranked) {
        List<Row> rows = new ArrayList<>();
        for (ArticleSales article : articles.subList(0, Math.min(limit, articles.size()))) {
            Object key = join.key(0, article.getItm8());
            List<OtherStore> elsewhere = others.stream()
                    .map(other -> other.find(key))
                    .filter(Objects::nonNull)
                    .toList();
            BigDecimal net = article.getSaleValueNet();
            rows.add(new Row(rows.size() + 1, article.getItm8(), article.getEan(), article.getName(),
                    article.getBrand(), article.getQuantity(), article.getSaleValueGross(), net,
                    article.getMarginValue(), Percent.of(article.getMarginValue(), article.getSaleValueGross()),
                    elsewhere, others.isEmpty() ? null : new ArticleLinkSource(ranked, article.getItm8(),
                            links.linkId(ranked, article.getItm8()) != null, elsewhere.size() < others.size())));
        }
        BigDecimal net = sum(articles, ArticleSales::getSaleValueNet);
        BigDecimal margin = sum(articles, ArticleSales::getMarginValue);
        return new Group(WHOLE_STORE.equals(code) ? null : code, names.get(code), articles.size(),
                sum(articles, ArticleSales::getQuantity), net, margin, Percent.of(margin, sum(articles, ArticleSales::getSaleValueGross)), rows);
    }

    private static BigDecimal sum(List<ArticleSales> articles, Function<ArticleSales, BigDecimal> value) {
        return articles.stream().map(value).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static final class Standing {

        private final Map<String, List<ArticleSales>> groups;
        private final int promotionSkipped;
        private final int noCostSkipped;
        private final List<Brand> brands;
        private final Map<String, OtherPlace> places = new HashMap<>();

        Standing(Map<String, List<ArticleSales>> groups, int promotionSkipped, int noCostSkipped, List<Brand> brands) {
            this.groups = groups;
            this.brands = brands;
            this.promotionSkipped = promotionSkipped;
            this.noCostSkipped = noCostSkipped;
            for (List<ArticleSales> group : groups.values()) {
                for (int index = 0; index < group.size(); index++) {
                    places.put(group.get(index).getItm8(), new OtherPlace(index + 1, group.get(index)));
                }
            }
        }

        int articleCount() {
            return places.size();
        }

        /** Miejsca po kluczu wspólnym dla połączonych artykułów; przy dwóch artykułach z jednym kluczem lepsze. */
        Map<Object, OtherPlace> places(JoinedSales join, int store) {
            Map<Object, OtherPlace> result = new HashMap<>();
            places.forEach((itm8, place) -> result.merge(join.key(store, itm8), place,
                    (first, second) -> first.rank <= second.rank ? first : second));
            return result;
        }
    }

    /** Ranking porównywanego sklepu po kluczu artykułu ({@link JoinedSales#key}). */
    private record Elsewhere(UUID storeId, Map<Object, OtherPlace> places) {

        OtherStore find(Object key) {
            OtherPlace place = places.get(key);
            if (place == null) {
                return null;
            }
            ArticleSales article = place.article;
            return new OtherStore(storeId, place.rank, article.getQuantity(), article.getMarginValue(),
                    Percent.of(article.getMarginValue(), article.getSaleValueGross()));
        }
    }

    private record Filter(List<String> nomenclatures, Set<String> brands, Set<String> suppliers) {
    }

    private record OtherPlace(int rank, ArticleSales article) {
    }
}
