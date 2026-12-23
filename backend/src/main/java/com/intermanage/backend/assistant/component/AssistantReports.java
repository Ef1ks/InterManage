package com.intermanage.backend.assistant.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import com.intermanage.backend.assistant.dto.AssistantReport;
import com.intermanage.backend.common.component.Percent;
import com.intermanage.backend.common.component.ReportPeriod;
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

    /** Raporty do otwarcia; nazwy są wartościami parametru narzędzia. */
    public enum Kind {
        TOP_SALES, PERIOD_SALES, ZERO_STOCK, NEGATIVE_STOCK, SLOW_MOVING, DELIVERY_CHECK, PROTOCOLS, SUPPLIER_TURNOVER,
        PRICE_OPPORTUNITIES, DEPARTMENT_GROWTH
    }

    /** Filtry od modelu; niepotrzebne w danym raporcie są pomijane. */
    public record Request(Kind kind, LocalDate from, LocalDate to, List<String> nomenclatures, String measure,
            Integer limit, String breakdown, String protocol, String supplier, String anomaly) {

        Request period(LocalDate newFrom, LocalDate newTo) {
            return new Request(kind, newFrom, newTo, nomenclatures, measure, limit, breakdown, protocol, supplier,
                    anomaly);
        }
    }

    /** Raport do pokazania i podsumowanie dla modelu. */
    public record Opened(AssistantReport report, Map<String, Object> summary) {
    }

    /** Ile najważniejszych pozycji dostaje model; resztę widać w raporcie. */
    private static final int SUMMARY_ROWS = 8;
    private static final int TOP_DEFAULT = 20;
    private static final int TOP_MAX = 200;
    private static final int SLOW_MOVING_DAYS = 28;
    /** Rok wcześniej to 52 pełne tygodnie, żeby zgadzały się dni tygodnia. */
    private static final int YEAR_AGO_DAYS = 364;
    /** Jak w raporcie: przy pojedynczych sztukach procent marży jest przypadkowy. */
    private static final BigDecimal MIN_QUANTITY_FOR_PERCENT = BigDecimal.valueOf(5);
    /** Okresy do wyboru w weryfikacji przyjęć. */
    private static final List<Integer> DELIVERY_CHECK_DAYS = List.of(7, 14, 30, 60, 90, 180, 365);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d.MM.yyyy");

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

    public AssistantReports(SalesReportService sales, TopSalesService topSales, ZeroStockService zeroStock,
            NegativeStockService negativeStock, SlowMovingService slowMoving, LowMarginService deliveryCheck,
            ProtocolReportService protocols, SupplierTurnoverService turnover,
            PriceOpportunityService opportunities, DepartmentGrowthService departmentGrowth) {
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
    }

    /** {@code userId}: osoba pytająca; okazje cenowe porównują jej sklepy. */
    public Opened open(UUID storeId, UUID userId, Request request) {
        Map<String, String> names = sales.nomenclatures(storeId).stream()
                .collect(Collectors.toMap(NomenclatureOption::code, option -> cleanName(option.name()), (a, b) -> a));
        request.nomenclatures().stream().filter(code -> !names.containsKey(code)).findFirst().ifPresent(code -> {
            throw ApiException.badRequest("W sklepie nie ma nomenklatury " + code
                    + "; znajdź kod przez find_nomenclature");
        });
        return switch (request.kind()) {
            case TOP_SALES -> topSales(storeId, request, names);
            case PERIOD_SALES -> periodSales(storeId, request, names);
            case ZERO_STOCK -> zeroStock(storeId, request, names);
            case NEGATIVE_STOCK -> negativeStock(storeId, request, names);
            case SLOW_MOVING -> slowMoving(storeId, request, names);
            case DELIVERY_CHECK -> deliveryCheck(storeId, request);
            case PROTOCOLS -> protocols(storeId, request, names);
            case SUPPLIER_TURNOVER -> turnover(storeId, request);
            case PRICE_OPPORTUNITIES -> priceOpportunities(storeId, userId, request, names);
            case DEPARTMENT_GROWTH -> departmentGrowth(storeId, userId, request, names);
        };
    }

    private Opened topSales(UUID storeId, Request request, Map<String, String> names) {
        checkPeriod(request);
        TopSalesMetric metric = switch (request.measure() == null ? "" : request.measure()) {
            case "margin" -> TopSalesMetric.MARGIN;
            case "margin_percent" -> TopSalesMetric.MARGIN_PERCENT;
            default -> TopSalesMetric.QUANTITY;
        };
        int limit = Math.clamp(request.limit() == null ? TOP_DEFAULT : request.limit(), 1, TOP_MAX);
        TopSalesReport report = topSales.report(storeId, request.from(), request.to(), metric, TopSalesLevel.STORE,
                limit, metric == TopSalesMetric.MARGIN_PERCENT ? MIN_QUANTITY_FOR_PERCENT : BigDecimal.ZERO,
                request.nomenclatures(), List.of(), List.of(), List.of(), storeId);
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
        return opened(withCodes(page, request.nomenclatures()), "Topy sprzedażowe",
                details(names, request.nomenclatures(), measured, range(request)),
                fields("articles", report.groups().stream().mapToInt(TopSalesReport.Group::articleCount).sum(),
                        "top", report.groups().stream().flatMap(group -> group.rows().stream()).limit(SUMMARY_ROWS)
                                .map(row -> fields("itm8", row.itm8(), "name", row.name(), "brand", row.brand(),
                                        "quantity", row.quantity(), "saleGross", money(row.saleValueGross()),
                                        "marginValue", money(row.marginValue()), "marginPercent",
                                        row.marginPercent()))
                                .toList()));
    }

    private Opened periodSales(UUID storeId, Request request, Map<String, String> names) {
        checkPeriod(request);
        SalesHistoryResponse history = sales.history(storeId, request.from(), request.to(), null, null, false,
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
        return opened(withCodes(page, request.nomenclatures()), "Sprzedaż okresu",
                details(names, request.nomenclatures(), split, range(request)),
                fields("quantity", total.quantity(), "saleGross", money(total.saleValueGross()), "saleNet",
                        money(total.saleValueNet()), "marginValue", money(total.marginValue()), "marginPercent",
                        Percent.of(total.marginValue(), total.saleValueGross()), "lossesPurchaseValue",
                        money(history.lossValue())));
    }

    private Opened zeroStock(UUID storeId, Request request, Map<String, String> names) {
        // Raport zaczyna się od wyboru działów; bez działu w pytaniu bierzemy wszystkie rejony.
        List<String> codes = !request.nomenclatures().isEmpty() ? request.nomenclatures()
                : names.keySet().stream().filter(code -> code.length() == 2).sorted().toList();
        ZeroStockReport report = zeroStock.report(storeId, codes);
        if (report.cadencierGeneratedAt() == null) {
            throw ApiException.conflict(
                    "Sklep nie ma wgranej listy cadencier, więc raport zerówek nie ma z czego się policzyć");
        }
        return opened(withCodes(page("zerowki"), codes), "Raport zerówek", details(names, request.nomenclatures()),
                fields("articles", report.itemCount(), "alreadyOrdered", report.groups().stream()
                        .flatMap(group -> group.items().stream()).filter(item -> item.orderedQuantity() != null)
                        .count(), "stockFrom", report.stockReportGeneratedAt(),
                        "largestFamilies", report.groups().stream()
                                .sorted(Comparator.comparingInt(
                                        (ZeroStockReport.Group group) -> group.items().size()).reversed())
                                .limit(SUMMARY_ROWS)
                                .map(group -> fields("code", group.code(), "name", group.name(), "articles",
                                        group.items().size()))
                                .toList()));
    }

    private Opened negativeStock(UUID storeId, Request request, Map<String, String> names) {
        NegativeStockReport report = negativeStock.report(storeId, new NegativeStockRequest(
                NegativeStockDelivery.ANY, null, null, null, false, request.nomenclatures(), null));
        BigDecimal value = report.items().stream().map(NegativeStockReport.Item::stockValue).filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return opened(withCodes(page("ujemne-stany").queryParam("dostawy", "wszystkie"), request.nomenclatures()),
                "Ujemne stany", details(names, request.nomenclatures()),
                fields("articles", report.items().size(), "stockValue", money(value), "stockFrom",
                        report.stockReportGeneratedAt(), "info", "Bez rejonów produkcji (można je włączyć w raporcie)",
                        "largest", report.items().stream().filter(item -> item.stockValue() != null)
                                .sorted(Comparator.comparing(NegativeStockReport.Item::stockValue))
                                .limit(SUMMARY_ROWS)
                                .map(item -> fields("itm8", item.itm8(), "name", item.name(), "brand", item.brand(),
                                        "stock", item.stock(), "stockValue", money(item.stockValue()),
                                        "lastDelivery", item.lastDeliveryDate()))
                                .toList()));
    }

    private Opened slowMoving(UUID storeId, Request given, Map<String, String> names) {
        LocalDate lastSale = sales.overview(storeId).lastSaleDate();
        LocalDate yesterday = LocalDate.now(StoreTime.ZONE).minusDays(1);
        LocalDate to = given.to() != null ? given.to()
                : lastSale != null && lastSale.isBefore(yesterday) ? lastSale : yesterday;
        Request request = given.period(given.from() != null ? given.from() : to.minusDays(SLOW_MOVING_DAYS - 1L), to);
        checkPeriod(request);
        SlowMovingReport report = slowMoving.report(storeId, new SlowMovingRequest(request.from(), request.to(), null,
                request.nomenclatures(), null, null, null, null, null, null, false, false, null, "value", "desc"));
        return opened(withCodes(withPeriod(page("niesprzedajace-sie"), request), request.nomenclatures()),
                "Niesprzedające się artykuły", details(names, request.nomenclatures(), range(request)),
                fields("from", request.from(), "to", request.to(), "maxWeeklyRotation", report.maxRotation(),
                        "articles", report.itemCount(), "withoutAnySale", report.unsoldCount(), "stockValue",
                        money(report.stockValue()), "stockFrom", report.stockReportGeneratedAt(),
                        "largest", report.items().stream().limit(SUMMARY_ROWS)
                                .map(item -> fields("itm8", item.itm8(), "name", item.name(), "brand", item.brand(),
                                        "stock", item.stock(), "stockValue", money(item.stockValue()), "sold",
                                        item.soldQuantity(), "supplier", item.supplierName()))
                                .toList()));
    }

    /** Artykuł z anomalią w swoim przyjęciu. */
    private record Suspect(LowMarginReport.Delivery delivery, LowMarginReport.Line line) {
    }

    private Opened deliveryCheck(UUID storeId, Request request) {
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
        LowMarginReport report = deliveryCheck.report(storeId, days);
        List<Suspect> found = report.deliveries().stream()
                .flatMap(delivery -> delivery.lines().stream()
                        .filter(line -> wanted == null ? !line.anomalies().isEmpty()
                                : line.anomalies().contains(wanted))
                        .map(line -> new Suspect(delivery, line)))
                .sorted(Comparator.comparing((Suspect one) -> one.line().lossValue(),
                        Comparator.nullsFirst(Comparator.<BigDecimal>naturalOrder())).reversed())
                .toList();
        return opened(page, "Weryfikacja przyjęć", details(null, List.of(), label, "ostatnie " + days + " dni"),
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
                                .toList()));
    }

    private Opened protocols(UUID storeId, Request request, Map<String, String> names) {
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
        ProtocolReportResponse report = protocols.report(storeId, kind, ProtocolReportGrouping.ARTICLE, null,
                request.from(), request.to(), null, null, request.nomenclatures(), List.of());
        UriComponentsBuilder page = withPeriod(page("protokoly"), request).queryParam("protokol", param)
                .queryParam("grupuj", "artykul");
        return opened(withCodes(page, request.nomenclatures()),
                "Protokoły: " + (kind == ProtocolKind.TRANSFER ? "ruchy międzymagazynowe" : param.replace('-', ' ')),
                details(names, request.nomenclatures(), range(request)),
                fields("articles", report.groups().size(), "purchaseValueNet", money(report.total().purchaseValue()),
                        "saleValueGross", money(report.total().saleValueGross()), "documentsUntil",
                        report.documentsCoveredUntil(),
                        "largest", report.groups().stream().limit(SUMMARY_ROWS)
                                .map(group -> fields("itm8", group.key(), "name", group.name(), "quantity",
                                        group.current().quantity(), "purchaseValueNet",
                                        money(group.current().purchaseValue())))
                                .toList()));
    }

    private Opened turnover(UUID storeId, Request request) {
        checkPeriod(request);
        TurnoverSupplier supplier = supplier(storeId, request.supplier());
        SupplierTurnoverReport report = turnover.report(storeId, supplier.code(), request.from(), request.to());
        List<Map<String, Object>> months = new ArrayList<>();
        for (int i = 0; i < report.months().size(); i++) {
            months.add(fields("month", report.months().get(i).toString().substring(0, 7), "deliveries",
                    report.deliveries().get(i), "purchaseNet", money(report.totals().get(i).net())));
        }
        return opened(withPeriod(page("obroty-dostawcow"), request).queryParam("dostawca", supplier.code()),
                "Obroty z dostawcami", details(null, List.of(), supplier.name(), range(request)),
                fields("supplier", supplier.name(), "supplierCode", supplier.code(), "purchaseNet",
                        money(report.total().net()), "corrections", money(report.total().corrections()), "months",
                        months, "documentsUntil", report.documentsCoveredUntil()));
    }

    /** Dostawca z przyjęć sklepu po kodzie albo fragmencie nazwy; gdy pasuje kilku, model wybiera albo dopytuje. */
    private TurnoverSupplier supplier(UUID storeId, String value) {
        if (value == null || value.isBlank()) {
            throw ApiException.badRequest("Podaj dostawcę (supplier): nazwa albo kod");
        }
        List<TurnoverSupplier> all = turnover.suppliers(storeId);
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
    private Opened priceOpportunities(UUID storeId, UUID userId, Request request, Map<String, String> names) {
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
        List<PriceOpportunityService.Summary> all = opportunities.summary(storeId, userId,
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
        return opened(withCodes(page, request.nomenclatures()), "Okazje cenowe",
                details(names, request.nomenclatures(), raiseOnly ? "podwyżki" : purchaseOnly ? "tańszy zakup"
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
                                .toList()));
    }

    /**
     * Działy na tle sklepu: okres wobec tych samych dni tygodnia rok wcześniej (364 dni, jak w raporcie). Dział z pytania
     * otwiera się od razu rozwinięty. Model dostaje fakty działów i zapisane wyjaśnienia, bez osobnego zapytania do AI.
     */
    private Opened departmentGrowth(UUID storeId, UUID userId, Request request, Map<String, String> names) {
        checkPeriod(request);
        DepartmentGrowthService.Periods periods = new DepartmentGrowthService.Periods(
                request.from().minusDays(YEAR_AGO_DAYS), request.to().minusDays(YEAR_AGO_DAYS), request.from(),
                request.to());
        DepartmentGrowthReport report = departmentGrowth.report(storeId, userId, periods);
        Map<String, String> facts = departmentGrowth.facts(storeId, userId, periods);
        List<String> regions = request.nomenclatures().stream().filter(code -> code.length() >= 2)
                .map(code -> code.substring(0, 2)).distinct().toList();
        UriComponentsBuilder page = withPeriod(page("dzialy-na-tle-sklepu"), request);
        if (regions.size() == 1) {
            page.queryParam("dzial", regions.getFirst());
        }
        List<DepartmentGrowthReport.Department> shown = report.departments().stream()
                .filter(one -> regions.isEmpty() || regions.contains(one.code())).toList();
        return opened(page, "Działy na tle sklepu", details(names, regions, range(request), "rok do roku"),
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
                                .toList()));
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

    // --- pomocnicze ---

    private static Opened opened(UriComponentsBuilder page, String title, String details,
            Map<String, Object> summary) {
        return new Opened(new AssistantReport(page.encode().build().toUriString(), title, details), summary);
    }

    private static void checkPeriod(Request request) {
        if (request.from() == null || request.to() == null) {
            throw ApiException.badRequest("Ten raport wymaga okresu: from i to");
        }
        ReportPeriod.check(request.from(), request.to());
    }

    private static UriComponentsBuilder page(String path) {
        return UriComponentsBuilder.fromPath("/raporty/" + path);
    }

    private static UriComponentsBuilder withPeriod(UriComponentsBuilder page, Request request) {
        return page.queryParam("okres", "wlasny").queryParam("od", request.from()).queryParam("do", request.to());
    }

    private static UriComponentsBuilder withCodes(UriComponentsBuilder page, List<String> codes) {
        codes.forEach(code -> page.queryParam("nom", code));
        return page;
    }

    private static String range(Request request) {
        return request.from().equals(request.to()) ? DAY.format(request.from())
                : DAY.format(request.from()) + " – " + DAY.format(request.to());
    }

    /** Filtry słowami: działy (do 3 nazw) albo cały sklep, potem reszta. {@code names} null = raport bez działów. */
    private static String details(Map<String, String> names, List<String> codes, String... more) {
        List<String> parts = new ArrayList<>();
        if (!codes.isEmpty()) {
            parts.add(codes.stream().limit(3).map(names::get).collect(Collectors.joining(", "))
                    + (codes.size() > 3 ? " i " + (codes.size() - 3) + " więcej" : ""));
        } else if (names != null) {
            parts.add("Cały sklep");
        }
        for (String part : more) {
            if (part != null && !part.isBlank()) {
                parts.add(part);
            }
        }
        return String.join(" · ", parts);
    }

    /** „01_DELIKATESY” → „DELIKATESY”. */
    static String cleanName(String name) {
        return name == null ? "" : name.replaceFirst("^\\d+[_ ]+", "").strip();
    }

    private static String plain(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").replace('ł', 'l')
                .replace('Ł', 'L').toLowerCase(Locale.ROOT).strip();
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }

    private static Map<String, Object> fields(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            if (keyValues[i + 1] != null) {
                map.put((String) keyValues[i], keyValues[i + 1]);
            }
        }
        return map;
    }
}
