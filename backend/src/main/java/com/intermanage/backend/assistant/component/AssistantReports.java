package com.intermanage.backend.assistant.component;

import static com.intermanage.backend.assistant.component.ReportPage.SUMMARY_ROWS;
import static com.intermanage.backend.assistant.component.ReportPage.article;
import static com.intermanage.backend.assistant.component.ReportPage.checkPeriod;
import static com.intermanage.backend.assistant.component.ReportPage.cleanName;
import static com.intermanage.backend.assistant.component.ReportPage.day;
import static com.intermanage.backend.assistant.component.ReportPage.department;
import static com.intermanage.backend.assistant.component.ReportPage.details;
import static com.intermanage.backend.assistant.component.ReportPage.fields;
import static com.intermanage.backend.assistant.component.ReportPage.money;
import static com.intermanage.backend.assistant.component.ReportPage.month;
import static com.intermanage.backend.assistant.component.ReportPage.opened;
import static com.intermanage.backend.assistant.component.ReportPage.page;
import static com.intermanage.backend.assistant.component.ReportPage.percent;
import static com.intermanage.backend.assistant.component.ReportPage.plain;
import static com.intermanage.backend.assistant.component.ReportPage.price;
import static com.intermanage.backend.assistant.component.ReportPage.quantity;
import static com.intermanage.backend.assistant.component.ReportPage.range;
import static com.intermanage.backend.assistant.component.ReportPage.table;
import static com.intermanage.backend.assistant.component.ReportPage.text;
import static com.intermanage.backend.assistant.component.ReportPage.total;
import static com.intermanage.backend.assistant.component.ReportPage.withCodes;
import static com.intermanage.backend.assistant.component.ReportPage.withPeriod;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import com.intermanage.backend.assistant.component.ReportPage.Col;
import com.intermanage.backend.assistant.component.ReportPage.Scope;
import com.intermanage.backend.assistant.dto.AssistantReport;
import com.intermanage.backend.assistant.dto.AssistantReportRequest;
import com.intermanage.backend.assistant.dto.AssistantReportView;
import com.intermanage.backend.common.component.Percent;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.nomenclature.dto.NomenclatureOption;
import com.intermanage.backend.pricecheck.dto.LowMarginReport;
import com.intermanage.backend.pricecheck.dto.PriceOpportunityReport;
import com.intermanage.backend.pricecheck.service.LowMarginService;
import com.intermanage.backend.pricecheck.service.PriceOpportunityService;
import com.intermanage.backend.sales.dto.DepartmentGrowthReport;
import com.intermanage.backend.sales.dto.NegativeStockDelivery;
import com.intermanage.backend.sales.dto.NegativeStockReport;
import com.intermanage.backend.sales.dto.NegativeStockRequest;
import com.intermanage.backend.sales.dto.PeriodSalesBreakdown;
import com.intermanage.backend.sales.dto.PeriodSalesReport;
import com.intermanage.backend.sales.dto.PeriodSalesRequest;
import com.intermanage.backend.sales.dto.PeriodSalesSlice;
import com.intermanage.backend.sales.dto.ProtocolReportGrouping;
import com.intermanage.backend.sales.dto.ProtocolReportResponse;
import com.intermanage.backend.sales.dto.SalesFigures;
import com.intermanage.backend.sales.dto.SalesHistoryResponse;
import com.intermanage.backend.sales.dto.SlowMovingReport;
import com.intermanage.backend.sales.dto.SlowMovingRequest;
import com.intermanage.backend.sales.dto.SupplierTurnoverReport;
import com.intermanage.backend.sales.dto.TopSalesLevel;
import com.intermanage.backend.sales.dto.TopSalesMetric;
import com.intermanage.backend.sales.dto.TopSalesReport;
import com.intermanage.backend.sales.dto.TurnoverSupplier;
import com.intermanage.backend.sales.dto.ZeroStockReport;
import com.intermanage.backend.sales.service.DepartmentGrowthService;
import com.intermanage.backend.sales.service.NegativeStockService;
import com.intermanage.backend.sales.service.PeriodSalesService;
import com.intermanage.backend.sales.service.ProtocolReportService;
import com.intermanage.backend.sales.service.SalesReportService;
import com.intermanage.backend.sales.service.SlowMovingService;
import com.intermanage.backend.sales.service.SupplierTurnoverService;
import com.intermanage.backend.sales.service.TopSalesService;
import com.intermanage.backend.sales.service.ZeroStockService;
import com.intermanage.backend.store.entity.ProtocolKind;

/**
 * Raporty aplikacji, które asystent otwiera przy odpowiedzi. Każdy raport trzyma filtry w adresie strony, więc tu
 * powstaje adres z filtrami (nazwy parametrów jak w komponentach raportów) i krótkie podsumowanie z tego samego serwisu
 * co raport, żeby model mógł napisać wniosek z prawdziwych liczb. Wszystkie wymagają {@code SALES:VIEW} (warunek
 * narzędzia).
 */
@Component
public class AssistantReports {

    /** Raport do pokazania i podsumowanie dla modelu. */
    public record Opened(AssistantReport report, Map<String, Object> summary) {
    }

    private static final int TOP_DEFAULT = 20;
    private static final int TOP_MAX = 200;
    private static final int SLOW_MOVING_DAYS = 28;
    /** Rok wcześniej to 52 pełne tygodnie, żeby zgadzały się dni tygodnia. */
    private static final int YEAR_AGO_DAYS = 364;
    /** Jak w raporcie: przy pojedynczych sztukach procent marży jest przypadkowy. */
    private static final BigDecimal MIN_QUANTITY_FOR_PERCENT = BigDecimal.valueOf(5);
    /** Okresy do wyboru w weryfikacji przyjęć. */
    private static final List<Integer> DELIVERY_CHECK_DAYS = List.of(7, 14, 30, 60, 90, 180, 365);

    private final SalesReportService sales;
    private final TopSalesService topSales;
    private final ZeroStockService zeroStock;
    private final NegativeStockService negativeStock;
    private final SlowMovingService slowMoving;
    private final LowMarginService deliveryCheck;
    private final ProtocolReportService protocols;
    private final SupplierTurnoverService turnover;
    private final PriceOpportunityService opportunities;
    private final DepartmentGrowthService departmentGrowth;
    private final PeriodSalesService periodSales;
    private final AssistantSalesReports salesReports;
    private final AssistantPriceReports priceReports;

    public AssistantReports(SalesReportService sales, TopSalesService topSales, ZeroStockService zeroStock,
            NegativeStockService negativeStock, SlowMovingService slowMoving, LowMarginService deliveryCheck,
            ProtocolReportService protocols, SupplierTurnoverService turnover,
            PriceOpportunityService opportunities, DepartmentGrowthService departmentGrowth,
            PeriodSalesService periodSales, AssistantSalesReports salesReports, AssistantPriceReports priceReports) {
        this.sales = sales;
        this.topSales = topSales;
        this.zeroStock = zeroStock;
        this.negativeStock = negativeStock;
        this.slowMoving = slowMoving;
        this.deliveryCheck = deliveryCheck;
        this.protocols = protocols;
        this.turnover = turnover;
        this.opportunities = opportunities;
        this.departmentGrowth = departmentGrowth;
        this.periodSales = periodSales;
        this.salesReports = salesReports;
        this.priceReports = priceReports;
    }

    /** {@code userId}: osoba pytająca; część raportów porównuje jej sklepy. */
    public Opened open(UUID storeId, UUID userId, AssistantReportRequest request) {
        ReportPage.Opened opened = compute(storeId, userId, request);
        return new Opened(opened.report(), opened.summary());
    }

    /** Ten sam raport policzony teraz, z tabelą do pokazania w aplikacji mobilnej. */
    public AssistantReportView view(UUID storeId, UUID userId, AssistantReportRequest request) {
        ReportPage.Opened opened = compute(storeId, userId, request);
        ReportPage.Table table = opened.table().get();
        return new AssistantReportView(opened.report().title(), opened.report().details(), opened.report().path(),
                table.content(), table.rowCount());
    }

    private ReportPage.Opened compute(UUID storeId, UUID userId, AssistantReportRequest request) {
        Map<String, String> names = sales.nomenclatures(storeId).stream()
                .collect(Collectors.toMap(NomenclatureOption::code, option -> cleanName(option.name()), (a, b) -> a));
        request.nomenclatures().stream().filter(code -> !names.containsKey(code)).findFirst().ifPresent(code -> {
            throw ApiException.badRequest("W sklepie nie ma nomenklatury " + code
                    + "; znajdź kod przez find_nomenclature");
        });
        Scope scope = new Scope(storeId, userId, request, names);
        return switch (request.kind()) {
            case TOP_SALES -> topSales(scope);
            case PERIOD_SALES -> periodSales(scope);
            case ZERO_STOCK -> zeroStock(scope);
            case NEGATIVE_STOCK -> negativeStock(scope);
            case SLOW_MOVING -> slowMoving(scope);
            case DELIVERY_CHECK -> deliveryCheck(scope);
            case PROTOCOLS -> protocols(scope);
            case SUPPLIER_TURNOVER -> turnover(scope);
            case PRICE_OPPORTUNITIES -> priceOpportunities(scope);
            case DEPARTMENT_GROWTH -> departmentGrowth(scope);
            case PERIOD_SUMMARY -> salesReports.periodSummary(scope);
            case DAILY_SALES -> salesReports.dailySales(scope);
            case SALES_COMPARISON -> salesReports.comparison(scope);
            case DELI_COSTS -> salesReports.deliCosts(scope);
            case COUNTER -> salesReports.counter(scope);
            case GRATIS -> salesReports.gratis(scope);
            case LOYALTY -> salesReports.loyalty(scope);
            case STOCK_GAPS -> salesReports.stockGaps(scope);
            case MISSING_ASSORTMENT -> salesReports.missingAssortment(scope);
            case ARTICLE_LIST -> salesReports.articleList(scope);
            case CURRENT_PROMOTIONS -> priceReports.currentPromotions(scope);
            case PROMOTION_RESULTS -> priceReports.promotionResults(scope);
            case ARTICLE_MARGINS -> priceReports.articleMargins(scope);
            case SHELF_PRICES -> priceReports.shelfPrices(scope);
            case PURCHASES_OUTSIDE_BASE -> priceReports.outsideBase(scope);
            case OVERPAYMENTS -> priceReports.overpayments(scope);
            case PURCHASE_PRICES -> priceReports.purchasePrices(scope);
        };
    }

    private ReportPage.Opened topSales(Scope scope) {
        AssistantReportRequest request = scope.request();
        checkPeriod(request);
        TopSalesMetric metric = switch (request.measure() == null ? "" : request.measure()) {
            case "margin" -> TopSalesMetric.MARGIN;
            case "margin_percent" -> TopSalesMetric.MARGIN_PERCENT;
            default -> TopSalesMetric.QUANTITY;
        };
        int limit = Math.clamp(request.limit() == null ? TOP_DEFAULT : request.limit(), 1, TOP_MAX);
        TopSalesReport report = topSales.report(scope.storeId(), request.from(), request.to(), metric, TopSalesLevel.STORE,
                limit, metric == TopSalesMetric.MARGIN_PERCENT ? MIN_QUANTITY_FOR_PERCENT : BigDecimal.ZERO,
                request.nomenclatures(), List.of(), List.of(), List.of(), scope.storeId());
        String param = switch (metric) {
            case QUANTITY -> "ilosc";
            case MARGIN -> "marza";
            case MARGIN_PERCENT -> "marza-procent";
        };
        String measured = switch (metric) {
            case QUANTITY -> "wg ilości";
            case MARGIN -> "wg marży zł";
            case MARGIN_PERCENT -> "wg marży %";
        };
        UriComponentsBuilder page = withPeriod(page("topy"), request).queryParam("top", param)
                .queryParam("poziom", "sklep").queryParam("ile", limit);
        return opened(scope, withCodes(page, request.nomenclatures()), "Topy sprzedażowe",
                details(scope.names(), request.nomenclatures(), measured, range(request)),
                fields("articles", report.groups().stream().mapToInt(TopSalesReport.Group::articleCount).sum(),
                        "top", report.groups().stream().flatMap(group -> group.rows().stream()).limit(SUMMARY_ROWS)
                                .map(row -> fields("itm8", row.itm8(), "name", row.name(), "brand", row.brand(),
                                        "quantity", row.quantity(), "saleGross", money(row.saleValueGross()),
                                        "marginValue", money(row.marginValue()), "marginPercent",
                                        row.marginPercent()))
                                .toList()),
                () -> table("Topy sprzedażowe " + measured, report.groups().stream()
                        .flatMap(group -> group.rows().stream()).toList(), TopSalesReport.Row::itm8, null, List.of(
                                text("Artykuł", row -> row.rank() + ". " + article(row.itm8(), row.name(),
                                        row.brand())),
                                quantity("Ilość", TopSalesReport.Row::quantity),
                                money("Sprzedaż brutto", TopSalesReport.Row::saleValueGross),
                                money("Marża zł", TopSalesReport.Row::marginValue),
                                percent("Marża", TopSalesReport.Row::marginPercent))));
    }

    private ReportPage.Opened periodSales(Scope scope) {
        AssistantReportRequest request = scope.request();
        checkPeriod(request);
        SalesHistoryResponse history = sales.history(scope.storeId(), request.from(), request.to(), null, null, false,
                request.nomenclatures().isEmpty() ? null : request.nomenclatures());
        SalesFigures total = history.total();
        UriComponentsBuilder page = withPeriod(page("sprzedaz-okresu"), request);
        String split = null;
        switch (request.breakdown() == null ? "" : request.breakdown()) {
            case "day" -> {
                page.queryParam("podzial", "dni");
                split = "po dniach";
            }
            case "week" -> {
                page.queryParam("podzial", "tygodnie");
                split = "po tygodniach";
            }
            case "month" -> {
                page.queryParam("podzial", "miesiace");
                split = "po miesiącach";
            }
            default -> {
            }
        }
        return opened(scope, withCodes(page, request.nomenclatures()), "Sprzedaż okresu",
                details(scope.names(), request.nomenclatures(), split, range(request)),
                fields("quantity", total.quantity(), "saleGross", money(total.saleValueGross()), "saleNet",
                        money(total.saleValueNet()), "marginValue", money(total.marginValue()), "marginPercent",
                        Percent.of(total.marginValue(), total.saleValueGross()), "lossesPurchaseValue",
                        money(history.lossValue())),
                () -> periodTable(scope));
    }

    /** Podział okresu albo rejony i ich rodziny. */
    private ReportPage.Table periodTable(Scope scope) {
        AssistantReportRequest request = scope.request();
        PeriodSalesBreakdown breakdown = switch (AssistantReportRequest.text(request.breakdown())) {
            case "day" -> PeriodSalesBreakdown.DAY;
            case "week" -> PeriodSalesBreakdown.WEEK;
            case "month" -> PeriodSalesBreakdown.MONTH;
            default -> PeriodSalesBreakdown.NONE;
        };
        PeriodSalesRequest query = new PeriodSalesRequest(request.from(), request.to(), request.nomenclatures(), null,
                null, null, null, null, breakdown, DayOfWeek.MONDAY, null, null);
        if (breakdown != PeriodSalesBreakdown.NONE) {
            List<PeriodSalesSlice> slices = periodSales.periods(scope.storeId(), query, scope.userId());
            return table("Sprzedaż okresu", slices, null, null, salesColumns(
                    text("Okres", slice -> ReportPage.range(slice.from(), slice.to())), PeriodSalesSlice::figures));
        }
        PeriodSalesReport report = periodSales.report(scope.storeId(), query, scope.userId());
        PeriodSalesReport.Figures all = report.total();
        return table("Sprzedaż okresu", report.regions().stream()
                .flatMap(region -> Stream.concat(Stream.of(region), region.children().stream())).toList(), null,
                total("Razem", all.quantity(), money(all.saleValueGross()), money(all.marginValue()),
                        all.marginPercent()),
                salesColumns(text("Dział", node -> department(node.code(), node.name())),
                        PeriodSalesReport.Node::figures));
    }

    private static <T> List<Col<T>> salesColumns(Col<T> first, Function<T, PeriodSalesReport.Figures> figures) {
        return List.of(first, quantity("Ilość", row -> figures.apply(row).quantity()),
                money("Sprzedaż brutto", row -> figures.apply(row).saleValueGross()),
                money("Marża zł", row -> figures.apply(row).marginValue()),
                percent("Marża", row -> figures.apply(row).marginPercent()));
    }

    private ReportPage.Opened zeroStock(Scope scope) {
        AssistantReportRequest request = scope.request();
        // Raport zaczyna się od wyboru działów; bez działu w pytaniu bierzemy wszystkie rejony.
        List<String> codes = !request.nomenclatures().isEmpty() ? request.nomenclatures()
                : scope.names().keySet().stream().filter(code -> code.length() == 2).sorted().toList();
        ZeroStockReport report = zeroStock.report(scope.storeId(), codes);
        if (report.cadencierGeneratedAt() == null) {
            throw ApiException.conflict(
                    "Sklep nie ma wgranej listy cadencier, więc raport zerówek nie ma z czego się policzyć");
        }
        return opened(scope, withCodes(page("zerowki"), codes), "Raport zerówek", details(scope.names(), request.nomenclatures()),
                fields("articles", report.itemCount(), "alreadyOrdered", report.groups().stream()
                        .flatMap(group -> group.items().stream()).filter(item -> item.orderedQuantity() != null)
                        .count(), "stockFrom", report.stockReportGeneratedAt(),
                        "largestFamilies", report.groups().stream()
                                .sorted(Comparator.comparingInt(
                                        (ZeroStockReport.Group group) -> group.items().size()).reversed())
                                .limit(SUMMARY_ROWS)
                                .map(group -> fields("code", group.code(), "name", group.name(), "articles",
                                        group.items().size()))
                                .toList()),
                () -> table("Raport zerówek", report.groups().stream().flatMap(group -> group.items().stream())
                        .toList(), ZeroStockReport.Item::itm8, null, List.of(
                                text("Artykuł", item -> article(item.itm8(), item.name(), item.brand())),
                                quantity("Stan", ZeroStockReport.Item::stock),
                                quantity("Zamówione", ZeroStockReport.Item::orderedQuantity))));
    }

    private ReportPage.Opened negativeStock(Scope scope) {
        AssistantReportRequest request = scope.request();
        NegativeStockReport report = negativeStock.report(scope.storeId(), new NegativeStockRequest(
                NegativeStockDelivery.ANY, null, null, null, false, request.nomenclatures(), null));
        BigDecimal value = report.items().stream().map(NegativeStockReport.Item::stockValue).filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return opened(scope, withCodes(page("ujemne-stany").queryParam("dostawy", "wszystkie"), request.nomenclatures()),
                "Ujemne stany", details(scope.names(), request.nomenclatures()),
                fields("articles", report.items().size(), "stockValue", money(value), "stockFrom",
                        report.stockReportGeneratedAt(), "info", "Bez rejonów produkcji (można je włączyć w raporcie)",
                        "largest", report.items().stream().filter(item -> item.stockValue() != null)
                                .sorted(Comparator.comparing(NegativeStockReport.Item::stockValue))
                                .limit(SUMMARY_ROWS)
                                .map(item -> fields("itm8", item.itm8(), "name", item.name(), "brand", item.brand(),
                                        "stock", item.stock(), "stockValue", money(item.stockValue()),
                                        "lastDelivery", item.lastDeliveryDate()))
                                .toList()),
                () -> table("Ujemne stany", report.items().stream()
                        .sorted(Comparator.comparing(NegativeStockReport.Item::stockValue,
                                Comparator.nullsLast(Comparator.naturalOrder()))).toList(),
                        NegativeStockReport.Item::itm8, null, List.of(
                                text("Artykuł", item -> article(item.itm8(), item.name(), item.brand())),
                                quantity("Stan", NegativeStockReport.Item::stock),
                                money("Wartość", NegativeStockReport.Item::stockValue),
                                quantity("Sprzedane", NegativeStockReport.Item::soldQuantity),
                                day("Ostatnia dostawa", NegativeStockReport.Item::lastDeliveryDate),
                                text("Dostawca", NegativeStockReport.Item::supplierName))));
    }

    private ReportPage.Opened slowMoving(Scope asked) {
        AssistantReportRequest given = asked.request();
        LocalDate lastSale = sales.overview(asked.storeId()).lastSaleDate();
        LocalDate yesterday = LocalDate.now(StoreTime.ZONE).minusDays(1);
        LocalDate to = given.to() != null ? given.to()
                : lastSale != null && lastSale.isBefore(yesterday) ? lastSale : yesterday;
        Scope scope = asked.with(given.period(given.from() != null ? given.from()
                : to.minusDays(SLOW_MOVING_DAYS - 1L), to));
        AssistantReportRequest request = scope.request();
        checkPeriod(request);
        SlowMovingReport report = slowMoving.report(scope.storeId(), new SlowMovingRequest(request.from(), request.to(), null,
                request.nomenclatures(), null, null, null, null, null, null, false, false, null, "value", "desc"));
        return opened(scope, withCodes(withPeriod(page("niesprzedajace-sie"), request), request.nomenclatures()),
                "Niesprzedające się artykuły", details(scope.names(), request.nomenclatures(), range(request)),
                fields("from", request.from(), "to", request.to(), "maxWeeklyRotation", report.maxRotation(),
                        "articles", report.itemCount(), "withoutAnySale", report.unsoldCount(), "stockValue",
                        money(report.stockValue()), "stockFrom", report.stockReportGeneratedAt(),
                        "largest", report.items().stream().limit(SUMMARY_ROWS)
                                .map(item -> fields("itm8", item.itm8(), "name", item.name(), "brand", item.brand(),
                                        "stock", item.stock(), "stockValue", money(item.stockValue()), "sold",
                                        item.soldQuantity(), "supplier", item.supplierName()))
                                .toList()),
                () -> new ReportPage.Table(table("Niesprzedające się artykuły", report.items(),
                        SlowMovingReport.Item::itm8, null, List.of(
                                text("Artykuł", item -> article(item.itm8(), item.name(), item.brand())),
                                quantity("Stan", SlowMovingReport.Item::stock),
                                money("Wartość", SlowMovingReport.Item::stockValue),
                                quantity("Sprzedane", SlowMovingReport.Item::soldQuantity),
                                day("Ostatnia dostawa", SlowMovingReport.Item::lastDeliveryDate),
                                text("Dostawca", SlowMovingReport.Item::supplierName))).content(),
                        report.itemCount()));
    }

    /** Artykuł z anomalią w swoim przyjęciu. */
    private record Suspect(LowMarginReport.Delivery delivery, LowMarginReport.Line line) {
    }

    private ReportPage.Opened deliveryCheck(Scope scope) {
        AssistantReportRequest request = scope.request();
        // Raport zna tylko okresy „ostatnie N dni”: najkrótszy, który obejmuje pytany początek.
        long asked = request.from() == null ? 30
                : ChronoUnit.DAYS.between(request.from(), LocalDate.now(StoreTime.ZONE)) + 1;
        int days = DELIVERY_CHECK_DAYS.stream().filter(option -> option >= asked).findFirst()
                .orElse(DELIVERY_CHECK_DAYS.getLast());
        UriComponentsBuilder page = page("za-niskie-marze").queryParam("okres", days);
        LowMarginReport.Anomaly anomaly = null;
        String label = null;
        switch (request.anomaly() == null ? "" : request.anomaly()) {
            case "low_margin" -> {
                anomaly = LowMarginReport.Anomaly.LOW_MARGIN;
                page.queryParam("anomalia", "niska-marza");
                label = "za niska marża";
            }
            case "high_margin" -> {
                anomaly = LowMarginReport.Anomaly.HIGH_MARGIN;
                page.queryParam("anomalia", "wysoka-marza");
                label = "za wysoka marża";
            }
            case "overpaid" -> {
                anomaly = LowMarginReport.Anomaly.OVERPAID;
                page.queryParam("anomalia", "drozej");
                label = "drożej niż wcześniej";
            }
            case "outside_base" -> {
                anomaly = LowMarginReport.Anomaly.OUTSIDE_BASE;
                page.queryParam("anomalia", "poza-baza");
                label = "poza bazą";
            }
            default -> {
            }
        }
        LowMarginReport.Anomaly wanted = anomaly;
        LowMarginReport report = deliveryCheck.report(scope.storeId(), days);
        List<Suspect> found = report.deliveries().stream()
                .flatMap(delivery -> delivery.lines().stream()
                        .filter(line -> wanted == null ? !line.anomalies().isEmpty()
                                : line.anomalies().contains(wanted))
                        .map(line -> new Suspect(delivery, line)))
                .sorted(Comparator.comparing((Suspect one) -> one.line().lossValue(),
                        Comparator.nullsFirst(Comparator.<BigDecimal>naturalOrder())).reversed())
                .toList();
        return opened(scope, page, "Weryfikacja przyjęć", details(null, List.of(), label, "ostatnie " + days + " dni"),
                fields("lastDays", days, "requiredMarginsConfigured", report.marginsConfigured(),
                        "deliveries", found.stream().map(one -> one.delivery().id()).distinct().count(),
                        "articleLines", found.size(),
                        "largest", found.stream().limit(SUMMARY_ROWS)
                                .map(one -> fields("date", one.delivery().documentDate().toLocalDate(), "supplier",
                                        one.delivery().supplierName(), "delivery", one.delivery().number(), "itm8",
                                        one.line().itm8(), "name", one.line().name(), "marginPercent",
                                        one.line().marginPercent(), "requiredMargin", one.line().requiredMargin(),
                                        "possibleLoss", money(one.line().lossValue()), "anomalies",
                                        one.line().anomalies()))
                                .toList()),
                () -> table("Weryfikacja przyjęć", found, one -> one.line().itm8(), null, List.of(
                        text("Artykuł", one -> article(one.line().itm8(), one.line().name(), one.line().brand())),
                        text("Dostawca", one -> one.delivery().supplierName()),
                        day("Przyjęcie", one -> one.delivery().documentDate().toLocalDate()),
                        quantity("Ilość", one -> one.line().quantity()),
                        price("Zakup netto", one -> one.line().purchasePrice()),
                        money("Cena", one -> one.line().salePrice()),
                        percent("Marża", one -> one.line().marginPercent()),
                        percent("Wymagana", one -> one.line().requiredMargin()),
                        money("Możliwa strata", one -> one.line().lossValue()))));
    }

    private ReportPage.Opened protocols(Scope scope) {
        AssistantReportRequest request = scope.request();
        checkPeriod(request);
        ProtocolKind kind = switch (request.protocol() == null ? "" : request.protocol()) {
            case "store_needs" -> ProtocolKind.STORE_NEEDS;
            case "advertising" -> ProtocolKind.ADVERTISING;
            case "donation" -> ProtocolKind.DONATION;
            case "representation" -> ProtocolKind.REPRESENTATION;
            case "transfer" -> ProtocolKind.TRANSFER;
            default -> ProtocolKind.LIQUIDATION;
        };
        String param = switch (kind) {
            case LIQUIDATION -> "likwidacje";
            case STORE_NEEDS -> "potrzeby-sklepu";
            case ADVERTISING -> "reklama";
            case DONATION -> "darowizny";
            case REPRESENTATION -> "reprezentacja";
            case TRANSFER -> "mm";
        };
        ProtocolReportResponse report = protocols.report(scope.storeId(), kind, ProtocolReportGrouping.ARTICLE, null,
                request.from(), request.to(), null, null, request.nomenclatures(), List.of());
        UriComponentsBuilder page = withPeriod(page("protokoly"), request).queryParam("protokol", param)
                .queryParam("grupuj", "artykul");
        return opened(scope, withCodes(page, request.nomenclatures()),
                "Protokoły: " + (kind == ProtocolKind.TRANSFER ? "ruchy międzymagazynowe" : param.replace('-', ' ')),
                details(scope.names(), request.nomenclatures(), range(request)),
                fields("articles", report.groups().size(), "purchaseValueNet", money(report.total().purchaseValue()),
                        "saleValueGross", money(report.total().saleValueGross()), "documentsUntil",
                        report.documentsCoveredUntil(),
                        "largest", report.groups().stream().limit(SUMMARY_ROWS)
                                .map(group -> fields("itm8", group.key(), "name", group.name(), "quantity",
                                        group.current().quantity(), "purchaseValueNet",
                                        money(group.current().purchaseValue())))
                                .toList()),
                () -> table("Protokoły", report.groups(), ProtocolReportResponse.Group::key,
                        total("Razem", report.total().quantity(), money(report.total().purchaseValue()),
                                money(report.total().saleValueGross())), List.of(
                                        text("Artykuł", group -> article(group.key(), group.name(), null)),
                                        quantity("Ilość", group -> group.current().quantity()),
                                        money("Zakup netto", group -> group.current().purchaseValue()),
                                        money("W cenach sprzedaży", group -> group.current().saleValueGross()))));
    }

    private ReportPage.Opened turnover(Scope scope) {
        AssistantReportRequest request = scope.request();
        checkPeriod(request);
        TurnoverSupplier supplier = supplier(turnover.suppliers(scope.storeId()), request.supplier());
        SupplierTurnoverReport report = turnover.report(scope.storeId(), supplier.code(), request.from(), request.to());
        List<Map<String, Object>> months = new ArrayList<>();
        for (int i = 0; i < report.months().size(); i++) {
            months.add(fields("month", report.months().get(i).toString().substring(0, 7), "deliveries",
                    report.deliveries().get(i), "purchaseNet", money(report.totals().get(i).net())));
        }
        return opened(scope, withPeriod(page("obroty-dostawcow"), request).queryParam("dostawca", supplier.code()),
                "Obroty z dostawcami", details(null, List.of(), supplier.name(), range(request)),
                fields("supplier", supplier.name(), "supplierCode", supplier.code(), "purchaseNet",
                        money(report.total().net()), "corrections", money(report.total().corrections()), "months",
                        months, "documentsUntil", report.documentsCoveredUntil()),
                () -> table("Obroty z dostawcą " + supplier.name(), IntStream.range(0, report.months().size()).boxed()
                        .toList(), null, total("Razem", report.deliveries().stream().mapToLong(Long::longValue).sum(),
                                money(report.total().delivered()), money(report.total().corrections()),
                                money(report.total().net())), List.of(
                                        month("Miesiąc", report.months()::get),
                                        quantity("Dostawy", report.deliveries()::get),
                                        money("Zakup", i -> report.totals().get(i).delivered()),
                                        money("Korekty", i -> report.totals().get(i).corrections()),
                                        money("Po korektach", i -> report.totals().get(i).net()))));
    }

    /** Dostawca z przyjęć sklepu po kodzie albo fragmencie nazwy; gdy pasuje kilku, model wybiera albo dopytuje. */
    static TurnoverSupplier supplier(List<TurnoverSupplier> all, String value) {
        if (value == null || value.isBlank()) {
            throw ApiException.badRequest("Podaj dostawcę (supplier): nazwa albo kod");
        }
        String needle = plain(value);
        List<TurnoverSupplier> found = all.stream().filter(one -> one.code().equalsIgnoreCase(value.strip())).toList();
        if (found.isEmpty()) {
            found = all.stream().filter(one -> one.name() != null && plain(one.name()).contains(needle)).toList();
        }
        if (found.size() == 1) {
            return found.getFirst();
        }
        throw ApiException.badRequest(found.isEmpty()
                ? "W przyjęciach sklepu nie ma dostawcy „" + value + "”"
                : "Pasuje kilku dostawców, wybierz kod albo zapytaj osobę: " + found.stream().limit(SUMMARY_ROWS)
                        .map(one -> one.code() + " " + one.name() + " (ostatnia dostawa " + one.lastDelivery() + ")")
                        .collect(Collectors.joining("; ")));
    }

    /**
     * Okazje cenowe: okres sprzedaży z {@code from}-{@code to} zaokrąglony do najbliższego z raportu (bez nich 90 dni),
     * rodzaj z {@code measure}. Model dostaje fakty wierszy i zapisane uzasadnienia, bez osobnego zapytania do AI.
     */
    private ReportPage.Opened priceOpportunities(Scope scope) {
        AssistantReportRequest request = scope.request();
        int days = PriceOpportunityService.DEFAULT_DAYS;
        if (request.from() != null && request.to() != null && !request.from().isAfter(request.to())) {
            long length = ChronoUnit.DAYS.between(request.from(), request.to()) + 1;
            days = PriceOpportunityService.PERIODS.stream()
                    .min(Comparator.comparing((Integer period) -> Math.abs(period - length))).orElseThrow();
        }
        String measure = request.measure() == null ? "" : request.measure();
        boolean raiseOnly = measure.equals("raise");
        boolean purchaseOnly = measure.equals("purchase");
        boolean lowerOnly = measure.equals("lower");
        List<PriceOpportunityService.Summary> all = opportunities.summary(scope.storeId(), scope.userId(),
                new PriceOpportunityService.Request(days, request.nomenclatures()), Integer.MAX_VALUE);
        List<PriceOpportunityService.Summary> shown = all.stream()
                .filter(one -> lowerOnly == (one.row().lower() != null))
                // Jednorazowe okazje zakupu (dużo taniej tylko raz) to osobna kategoria raportu, nie okazja.
                .filter(one -> one.row().raise() != null || one.row().purchase() == null
                        || !one.row().purchase().oneOff())
                .filter(one -> !raiseOnly || one.row().raise() != null)
                .filter(one -> !purchaseOnly || one.row().purchase() != null)
                .toList();
        UriComponentsBuilder page = page("okazje-cenowe");
        if (days != PriceOpportunityService.DEFAULT_DAYS) {
            page.queryParam("dni", days);
        }
        if (raiseOnly) {
            page.queryParam("rodzaj", "podwyzka");
        } else if (purchaseOnly) {
            page.queryParam("rodzaj", "zakup");
        } else if (lowerOnly) {
            page.queryParam("widok", "odstrasza");
        }
        BigDecimal gain = shown.stream().map(one -> one.row().monthlyGain()).reduce(BigDecimal.ZERO, BigDecimal::add);
        return opened(scope, withCodes(page, request.nomenclatures()), "Okazje cenowe",
                details(scope.names(), request.nomenclatures(), raiseOnly ? "podwyżki" : purchaseOnly ? "tańszy zakup"
                        : lowerOnly ? "cena odstrasza klientów" : null,
                        "sprzedaż z " + days + " dni"),
                fields("articles", shown.size(), "raise", shown.stream().filter(one -> one.row().raise() != null)
                        .count(), "purchase", shown.stream().filter(one -> one.row().purchase() != null).count(),
                        "monthlyGainTotal", money(gain), "info", lowerOnly
                                ? "artykuły, którym cena odebrała klientów; monthlyGain = szacowana zmiana marży na "
                                        + "miesiąc po obniżce (ujemna = obniżka się nie zwróci)"
                                : "monthlyGain = więcej marży na miesiąc przy tej samej sprzedaży; ceny brutto "
                                        + "sprzedaży, zakupy netto",
                        "best", shown.stream().limit(SUMMARY_ROWS)
                                .map(one -> fields("itm8", one.row().itm8(), "name", one.row().name(),
                                        "monthlyGain", one.row().monthlyGain(), "facts", one.facts(), "note",
                                        note(one.row().note())))
                                .toList()),
                () -> table("Okazje cenowe", shown.stream().map(PriceOpportunityService.Summary::row).toList(),
                        PriceOpportunityReport.Row::itm8, null, List.of(
                                text("Artykuł", row -> article(row.itm8(), row.name(), row.brand())),
                                money("Marża więcej na miesiąc", PriceOpportunityReport.Row::monthlyGain),
                                money("Cena dziś", row -> row.raise() != null ? row.raise().price()
                                        : row.lower() != null ? row.lower().price() : null),
                                money("Cena proponowana", row -> row.raise() != null ? row.raise().suggestedPrice()
                                        : row.lower() != null ? row.lower().suggestedPrice() : null),
                                price("Nasz zakup", row -> row.purchase() == null ? null
                                        : row.purchase().ours().price()),
                                price("Tańszy zakup", row -> row.purchase() == null ? null
                                        : row.purchase().offer().price()),
                                text("Od kogo", row -> row.purchase() == null ? null
                                        : row.purchase().offer().supplierName()),
                                quantity("Sprzedaż na miesiąc", row -> row.strength().quantityPerMonth()))));
    }

    /**
     * Działy na tle sklepu: okres wobec tych samych dni tygodnia rok wcześniej (364 dni, jak w raporcie). Dział z pytania
     * otwiera się od razu rozwinięty. Model dostaje fakty działów i zapisane wyjaśnienia, bez osobnego zapytania do AI.
     */
    private ReportPage.Opened departmentGrowth(Scope scope) {
        AssistantReportRequest request = scope.request();
        checkPeriod(request);
        DepartmentGrowthService.Periods periods = new DepartmentGrowthService.Periods(
                request.from().minusDays(YEAR_AGO_DAYS), request.to().minusDays(YEAR_AGO_DAYS), request.from(),
                request.to());
        DepartmentGrowthReport report = departmentGrowth.report(scope.storeId(), scope.userId(), periods);
        Map<String, String> facts = departmentGrowth.facts(scope.storeId(), scope.userId(), periods);
        List<String> regions = request.nomenclatures().stream().filter(code -> code.length() >= 2)
                .map(code -> code.substring(0, 2)).distinct().toList();
        UriComponentsBuilder page = withPeriod(page("dzialy-na-tle-sklepu"), request);
        if (regions.size() == 1) {
            page.queryParam("dzial", regions.getFirst());
        }
        List<DepartmentGrowthReport.Department> shown = report.departments().stream()
                .filter(one -> regions.isEmpty() || regions.contains(one.code())).toList();
        return opened(scope, page, "Działy na tle sklepu", details(scope.names(), regions, range(request), "rok do roku"),
                fields("problem", report.problem(), "storeGrowthPercent", report.stores().getFirst().growth(),
                        "info", "dział odstaje, gdy różni się od wzrostu całego sklepu o co najmniej "
                                + report.threshold() + " p.p.; differencePoints = wzrost działu minus wzrost sklepu; "
                                + "excess = o ile zł więcej albo mniej, niż gdyby dział rósł jak sklep",
                        "departments", shown.stream()
                                .filter(one -> !regions.isEmpty() || facts.containsKey(one.code()))
                                .sorted(Comparator.comparing((DepartmentGrowthReport.Department one) ->
                                        one.excess().abs()).reversed())
                                .limit(SUMMARY_ROWS)
                                .map(one -> fields("code", one.code(), "name", one.name(), "growthPercent",
                                        one.growth(), "differencePoints", one.difference(), "excess", one.excess(),
                                        "facts", facts.get(one.code()), "note", note(one.note())))
                                .toList()),
                () -> table("Działy na tle sklepu", shown, null, null, List.of(
                        text("Dział", one -> department(one.code(), one.name())),
                        percent("Rok do roku", DepartmentGrowthReport.Department::growth),
                        percent("Różnica od sklepu (p.p.)", DepartmentGrowthReport.Department::difference),
                        money("Więcej albo mniej niż sklep", DepartmentGrowthReport.Department::excess),
                        money("Sprzedaż", DepartmentGrowthReport.Department::current),
                        money("Rok temu", DepartmentGrowthReport.Department::previous))));
    }

    private static String note(DepartmentGrowthReport.Note note) {
        if (note == null) {
            return null;
        }
        return note.why() + (note.otherStores() == null ? "" : " Inne sklepy: " + note.otherStores())
                + (note.actions().isEmpty() ? "" : " Co zrobić: " + String.join("; ", note.actions()))
                + (note.caution() == null ? "" : " Uwaga: " + note.caution());
    }

    private static String note(PriceOpportunityReport.Note note) {
        if (note == null) {
            return null;
        }
        return note.why() + (note.caution() == null ? "" : " Uwaga: " + note.caution());
    }
}
