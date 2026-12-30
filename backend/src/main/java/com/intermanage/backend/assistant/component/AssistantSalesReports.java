package com.intermanage.backend.assistant.component;

import static com.intermanage.backend.assistant.component.ReportPage.SUMMARY_ROWS;
import static com.intermanage.backend.assistant.component.ReportPage.article;
import static com.intermanage.backend.assistant.component.ReportPage.checkPeriod;
import static com.intermanage.backend.assistant.component.ReportPage.day;
import static com.intermanage.backend.assistant.component.ReportPage.department;
import static com.intermanage.backend.assistant.component.ReportPage.details;
import static com.intermanage.backend.assistant.component.ReportPage.fields;
import static com.intermanage.backend.assistant.component.ReportPage.money;
import static com.intermanage.backend.assistant.component.ReportPage.opened;
import static com.intermanage.backend.assistant.component.ReportPage.page;
import static com.intermanage.backend.assistant.component.ReportPage.percent;
import static com.intermanage.backend.assistant.component.ReportPage.price;
import static com.intermanage.backend.assistant.component.ReportPage.quantity;
import static com.intermanage.backend.assistant.component.ReportPage.range;
import static com.intermanage.backend.assistant.component.ReportPage.sum;
import static com.intermanage.backend.assistant.component.ReportPage.table;
import static com.intermanage.backend.assistant.component.ReportPage.text;
import static com.intermanage.backend.assistant.component.ReportPage.total;
import static com.intermanage.backend.assistant.component.ReportPage.withCodes;
import static com.intermanage.backend.assistant.component.ReportPage.withPeriod;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import com.intermanage.backend.assistant.component.ReportPage.Col;
import com.intermanage.backend.assistant.component.ReportPage.Opened;
import com.intermanage.backend.assistant.component.ReportPage.Scope;
import com.intermanage.backend.assistant.component.ReportPage.Table;
import com.intermanage.backend.assistant.dto.AssistantReportRequest;
import com.intermanage.backend.common.component.Percent;
import com.intermanage.backend.common.component.ReportPeriod;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.loyalty.dto.LoyaltyStatus;
import com.intermanage.backend.loyalty.service.LoyaltyCalculationService;
import com.intermanage.backend.sales.dto.ArticleListReport;
import com.intermanage.backend.sales.dto.ArticleListRequest;
import com.intermanage.backend.sales.dto.ComparisonChange;
import com.intermanage.backend.sales.dto.CounterReport;
import com.intermanage.backend.sales.dto.DailySalesReport;
import com.intermanage.backend.sales.dto.DailySalesRequest;
import com.intermanage.backend.sales.dto.GratisReportResponse;
import com.intermanage.backend.sales.dto.MissingAssortmentReport;
import com.intermanage.backend.sales.dto.MissingAssortmentRequest;
import com.intermanage.backend.sales.dto.PeriodSummaryResponse;
import com.intermanage.backend.sales.dto.SalesComparisonResponse;
import com.intermanage.backend.sales.dto.SalesComparisonRow;
import com.intermanage.backend.sales.dto.SalesFigures;
import com.intermanage.backend.sales.dto.SalesScope;
import com.intermanage.backend.sales.dto.StockGapKind;
import com.intermanage.backend.sales.dto.StockGapReport;
import com.intermanage.backend.sales.dto.StockGapRequest;
import com.intermanage.backend.sales.dto.TurnoverSupplier;
import com.intermanage.backend.sales.service.ArticleListService;
import com.intermanage.backend.sales.service.CounterReportService;
import com.intermanage.backend.sales.service.DailySalesService;
import com.intermanage.backend.sales.service.DeliCostReportService;
import com.intermanage.backend.sales.service.GratisReportService;
import com.intermanage.backend.sales.service.MissingAssortmentService;
import com.intermanage.backend.sales.service.PeriodSummaryService;
import com.intermanage.backend.sales.service.SalesReportService;
import com.intermanage.backend.sales.service.StockGapService;
import com.intermanage.backend.sales.service.SupplierTurnoverService;
import com.intermanage.backend.store.entity.Store;

/** Raporty asystenta o sprzedaży, stratach i brakach towaru. Zasady jak w {@link AssistantReports}. */
@Component
class AssistantSalesReports {

    /** Rok wcześniej to 52 pełne tygodnie, żeby zgadzały się dni tygodnia. */
    private static final int YEAR_AGO_DAYS = 364;
    private static final int WEEK_DAYS = 7;
    /** Okresy zakupów do wyboru w brakującym asortymencie (miesiące). */
    private static final List<Integer> ASSORTMENT_MONTHS = List.of(1, 3, 6, 12);

    private final SalesReportService sales;
    private final PeriodSummaryService summaries;
    private final DailySalesService daily;
    private final DeliCostReportService deliCosts;
    private final CounterReportService counters;
    private final GratisReportService gratis;
    private final LoyaltyCalculationService loyalty;
    private final StockGapService stockGaps;
    private final MissingAssortmentService assortment;
    private final ArticleListService articles;
    private final SupplierTurnoverService turnover;

    AssistantSalesReports(SalesReportService sales, PeriodSummaryService summaries, DailySalesService daily,
            DeliCostReportService deliCosts, CounterReportService counters, GratisReportService gratis,
            LoyaltyCalculationService loyalty, StockGapService stockGaps, MissingAssortmentService assortment,
            ArticleListService articles, SupplierTurnoverService turnover) {
        this.sales = sales;
        this.summaries = summaries;
        this.daily = daily;
        this.deliCosts = deliCosts;
        this.counters = counters;
        this.gratis = gratis;
        this.loyalty = loyalty;
        this.stockGaps = stockGaps;
        this.assortment = assortment;
        this.articles = articles;
        this.turnover = turnover;
    }

    /** Sprzedaż, marża i straty rejonów za okres. */
    Opened periodSummary(Scope scope) {
        AssistantReportRequest request = scope.request();
        checkPeriod(request);
        PeriodSummaryResponse report = summaries.summary(scope.storeId(), request.from(), request.to());
        List<PeriodSummaryResponse.Line> regions = report.lines().stream()
                .filter(line -> line.kind() == PeriodSummaryResponse.Kind.REGION).toList();
        List<String> asked = regionCodes(request);
        PeriodSummaryResponse.Figures all = report.total();
        return opened(scope, withPeriod(page("podsumowanie"), request), "Podsumowanie sprzedaży i strat",
                details(null, List.of(), range(request)),
                fields("saleGross", money(all.saleValueGross()), "saleNet", money(all.saleValueNet()), "marginValue",
                        money(all.marginValue()), "marginPercent", all.marginPercent(), "losses",
                        money(all.lossValue()), "lossPercent", all.lossPercent(), "marginAfterLosses",
                        money(all.marginAfterLossesValue()), "marginAfterLossesPercent",
                        all.marginAfterLossesPercent(), "lastSaleDate", report.lastSaleDate(), "documentsUntil",
                        report.documentsCoveredUntil(),
                        "regions", regions.stream().filter(line -> asked.isEmpty() || asked.contains(line.code()))
                                .sorted(Comparator.comparing((PeriodSummaryResponse.Line line) -> line.figures()
                                        .saleValueGross()).reversed())
                                .limit(asked.isEmpty() ? SUMMARY_ROWS * 2L : asked.size())
                                .map(line -> fields("code", line.code(), "name", line.name(), "saleGross",
                                        money(line.figures().saleValueGross()), "marginPercent",
                                        line.figures().marginPercent(), "marginBudgetPercent",
                                        line.marginBudgetPercent(), "losses", money(line.figures().lossValue()),
                                        "lossPercent", line.figures().lossPercent(), "maxLossPercent",
                                        line.maxLossPercent(), "marginAfterLosses",
                                        money(line.figures().marginAfterLossesValue())))
                                .toList()),
                () -> table("Podsumowanie sprzedaży i strat", regions, null, total("Razem",
                        money(all.saleValueGross()), money(all.marginValue()), all.marginPercent(),
                        money(all.lossValue()), all.lossPercent(), money(all.marginAfterLossesValue())), List.of(
                                text("Rejon", line -> department(line.code(), line.name())),
                                money("Sprzedaż brutto", line -> line.figures().saleValueGross()),
                                money("Marża zł", line -> line.figures().marginValue()),
                                percent("Marża", line -> line.figures().marginPercent()),
                                money("Straty", line -> line.figures().lossValue()),
                                percent("Straty %", line -> line.figures().lossPercent()),
                                money("Marża po stratach", line -> line.figures().marginAfterLossesValue()))));
    }

    /** Rejony pytanych pozycji: dwie pierwsze cyfry kodów. */
    private static List<String> regionCodes(AssistantReportRequest request) {
        return request.nomenclatures().stream().filter(code -> code.length() >= 2).map(code -> code.substring(0, 2))
                .distinct().toList();
    }

    private record DaySales(LocalDate date, DailySalesReport.Figures figures) {
    }

    /** Sprzedaż dzień po dniu, najwyżej {@link DailySalesService#MAX_DAYS} dni. */
    Opened dailySales(Scope scope) {
        AssistantReportRequest request = scope.request();
        checkPeriod(request);
        ReportPeriod.check(request.from(), request.to(), DailySalesService.MAX_DAYS);
        DailySalesReport report = daily.report(scope.storeId(), new DailySalesRequest(request.from(), request.to(),
                DailySalesRequest.Level.REGION, DailySalesRequest.Measure.GROSS, DailySalesRequest.Layout.DAYS_AS_ROWS,
                DailySalesRequest.Grouping.NOMENCLATURE));
        List<String> asked = regionCodes(request);
        // Jeden pytany rejon ma swoje dni, inaczej cały sklep.
        DailySalesReport.Line line = asked.size() != 1 ? report.total() : report.regions().stream()
                .filter(region -> asked.getFirst().equals(region.code())).findFirst().orElse(report.total());
        boolean region = line != report.total();
        List<DaySales> days = new ArrayList<>();
        for (int i = 0; i < report.days().size(); i++) {
            days.add(new DaySales(report.days().get(i), line.days().get(i)));
        }
        List<DaySales> sold = days.stream().filter(one -> one.figures() != null
                && one.figures().saleValueGross().signum() != 0)
                .sorted(Comparator.comparing((DaySales one) -> one.figures().saleValueGross()).reversed()).toList();
        UriComponentsBuilder page = withPeriod(page("sprzedaz-dzienna"), request);
        switch (AssistantReportRequest.text(request.measure())) {
            case "margin" -> page.queryParam("miara", "marza");
            case "margin_percent" -> page.queryParam("miara", "marza-procent");
            case "quantity" -> page.queryParam("miara", "ilosc");
            default -> {
            }
        }
        DailySalesReport.Figures all = line.sum();
        return opened(scope, page.queryParam("uklad", "dni-w-wierszach"), "Sprzedaż dzienna",
                details(null, List.of(), region ? department(line.code(), line.name()) : null, range(request)),
                fields("department", region ? line.name() : "cały sklep", "saleGross", money(all.saleValueGross()),
                        "marginValue", money(all.marginValue()), "marginPercent",
                        Percent.of(all.marginValue(), all.saleValueGross()), "daysWithSales", sold.size(),
                        "lastSaleDate", report.lastSaleDate(), "bestDays", sold.stream().limit(5)
                                .map(AssistantSalesReports::daySummary).toList(),
                        "worstDays", sold.size() <= 5 ? null : sold.reversed().stream().limit(5)
                                .map(AssistantSalesReports::daySummary).toList()),
                () -> table("Sprzedaż dzienna", days.stream().filter(one -> one.figures() != null).toList(), null,
                        total("Razem", money(all.saleValueGross()), money(all.marginValue()),
                                Percent.of(all.marginValue(), all.saleValueGross()), all.quantity()),
                        List.of(day("Dzień", DaySales::date),
                                money("Sprzedaż brutto", one -> one.figures().saleValueGross()),
                                money("Marża zł", one -> one.figures().marginValue()),
                                percent("Marża", one -> Percent.of(one.figures().marginValue(),
                                        one.figures().saleValueGross())),
                                quantity("Ilość", one -> one.figures().quantity()))));
    }

    private static Object daySummary(DaySales one) {
        return fields("date", one.date(), "saleGross", money(one.figures().saleValueGross()), "marginValue",
                money(one.figures().marginValue()));
    }

    private record Compared(LocalDate from, LocalDate to, String param, String label) {
    }

    /** Z czym porównać: rok temu (te same dni tygodnia), tydzień temu albo tyle samo dni tuż przed okresem. */
    private static Compared compared(AssistantReportRequest request) {
        return switch (AssistantReportRequest.text(request.compare())) {
            case "previous" -> {
                long days = ChronoUnit.DAYS.between(request.from(), request.to()) + 1;
                yield new Compared(request.from().minusDays(days), request.from().minusDays(1), "poprzedni",
                        "wobec poprzednich dni");
            }
            case "week" -> new Compared(request.from().minusDays(WEEK_DAYS), request.to().minusDays(WEEK_DAYS),
                    "tydzien", "wobec tygodnia wcześniej");
            default -> new Compared(request.from().minusDays(YEAR_AGO_DAYS), request.to().minusDays(YEAR_AGO_DAYS),
                    null, "wobec zeszłego roku");
        };
    }

    /**
     * Porównanie sprzedaży dwóch okresów. Raport obok zaczyna się od rejonów, a przy jednym pytanym dziale podsumowanie
     * i tabela w telefonie schodzą od razu poziom niżej.
     */
    Opened comparison(Scope scope) {
        AssistantReportRequest request = scope.request();
        checkPeriod(request);
        Compared compared = compared(request);
        ComparisonChange change = switch (AssistantReportRequest.text(request.view())) {
            case "declines" -> ComparisonChange.DECLINE;
            case "growths" -> ComparisonChange.GROWTH;
            default -> ComparisonChange.ALL;
        };
        CounterReport.Option other = otherStore(scope);
        List<String> codes = request.nomenclatures();
        String parent = codes.size() == 1 ? codes.getFirst() : null;
        SalesComparisonResponse report = sales.compare(scope.storeId(), compared.from(), compared.to(),
                request.from(), request.to(), parent, false, parent == null ? codes : List.of(),
                other == null ? null : other.id(), scope.userId(), change, SalesScope.ALL);
        UriComponentsBuilder page = withPeriod(page("porownanie"), request);
        if (compared.param() != null) {
            page.queryParam("porownaj", compared.param());
        }
        if (other != null) {
            page.queryParam("sklep", other.id());
        }
        if (change != ComparisonChange.ALL) {
            page.queryParam("zmiana", change == ComparisonChange.DECLINE ? "spadki" : "wzrosty");
        }
        return opened(scope, withCodes(page, codes), "Porównanie sprzedaży", details(scope.names(), codes,
                change == ComparisonChange.ALL ? null : change == ComparisonChange.DECLINE ? "spadki" : "wzrosty",
                other == null ? null : "obok sklep " + other.number(), range(request), compared.label()),
                comparisonSummary(report, compared, other), () -> comparisonTable("Porównanie sprzedaży", report,
                        other));
    }

    /** Sprzedaż garmażu z kosztem protokołów reprezentacji (towar ze sklepu zużyty w kuchni). */
    Opened deliCosts(Scope scope) {
        AssistantReportRequest request = scope.request();
        checkPeriod(request);
        Compared compared = compared(request);
        SalesComparisonResponse report = deliCosts.compare(scope.storeId(), compared.from(), compared.to(),
                request.from(), request.to(), null);
        UriComponentsBuilder page = withPeriod(page("koszty-garmazu"), request);
        if (compared.param() != null) {
            page.queryParam("porownaj", compared.param());
        }
        return opened(scope, page, "Koszty garmażu", details(null, List.of(), range(request), compared.label()),
                comparisonSummary(report, compared, null), () -> comparisonTable("Koszty garmażu", report, null));
    }

    private static Map<String, Object> comparisonSummary(SalesComparisonResponse report, Compared compared,
            CounterReport.Option other) {
        SalesFigures now = report.currentTotal();
        SalesFigures before = report.previousTotal();
        return fields("comparedWith", range(compared.from(), compared.to()), "saleGross", money(now.saleValueGross()),
                "saleGrossBefore", money(before.saleValueGross()), "changePercent", growth(now, before),
                "marginValue", money(now.marginValue()), "marginValueBefore", money(before.marginValue()),
                "marginPercent", margin(now), "marginPercentBefore", margin(before),
                "otherStore", other == null ? null : other.number() + " " + other.name(),
                "otherStoreSaleGross", report.otherTotal() == null ? null : money(report.otherTotal().saleValueGross()),
                "rows", report.rows().stream()
                        .sorted(Comparator.comparing((SalesComparisonRow row) -> difference(row).abs()).reversed())
                        .limit(SUMMARY_ROWS)
                        .map(row -> fields("code", row.code(), "name", row.name(), "brand", row.brand(), "saleGross",
                                money(row.current().saleValueGross()), "saleGrossBefore",
                                money(row.previous().saleValueGross()), "changePercent",
                                growth(row.current(), row.previous()), "marginPercent", margin(row.current()),
                                "otherStoreSaleGross", row.other() == null ? null
                                        : money(row.other().saleValueGross())))
                        .toList());
    }

    private static Table comparisonTable(String title, SalesComparisonResponse report, CounterReport.Option other) {
        boolean products = report.level() == SalesComparisonResponse.Level.PRODUCT;
        SalesFigures now = report.currentTotal();
        SalesFigures before = report.previousTotal();
        List<Col<SalesComparisonRow>> columns = new ArrayList<>(List.of(
                text(products ? "Artykuł" : "Dział", row -> products ? article(row.code(), row.name(), row.brand())
                        : department(row.code(), row.name())),
                money("Sprzedaż brutto", row -> row.current().saleValueGross()),
                money("Wcześniej", row -> row.previous().saleValueGross()),
                percent("Zmiana", row -> growth(row.current(), row.previous())),
                percent("Marża", row -> margin(row.current())),
                percent("Marża wcześniej", row -> margin(row.previous()))));
        List<Object> total = new ArrayList<>(total("Razem", money(now.saleValueGross()),
                money(before.saleValueGross()), growth(now, before), margin(now), margin(before)));
        if (other != null) {
            columns.add(money("Sklep " + other.number(), row -> row.other() == null ? null
                    : row.other().saleValueGross()));
            total.add(report.otherTotal() == null ? null : money(report.otherTotal().saleValueGross()));
        }
        return table(title, report.rows(), products ? SalesComparisonRow::code : null, total, columns);
    }

    private static BigDecimal difference(SalesComparisonRow row) {
        return row.current().saleValueGross().subtract(row.previous().saleValueGross());
    }

    private static BigDecimal growth(SalesFigures now, SalesFigures before) {
        return before.saleValueGross().signum() <= 0 ? null
                : Percent.of(now.saleValueGross().subtract(before.saleValueGross()), before.saleValueGross());
    }

    private static BigDecimal margin(SalesFigures figures) {
        return Percent.of(figures.marginValue(), figures.saleValueGross());
    }

    /** Drugi sklep po numerze; do wyboru są sklepy osoby i zaprzyjaźnione, jak w raportach. */
    private CounterReport.Option otherStore(Scope scope) {
        String number = AssistantReportRequest.text(scope.request().store());
        if (number.isEmpty()) {
            return null;
        }
        List<CounterReport.Option> options = counters.options(scope.storeId(), scope.userId());
        return options.stream().filter(option -> Store.sameNumber(option.number(), number)).findFirst()
                .orElseThrow(() -> ApiException.badRequest("Nie można porównać ze sklepem " + number + ". "
                        + (options.isEmpty() ? "Osoba nie ma innych sklepów do porównania"
                                : "Do wyboru: " + options.stream().map(one -> one.number() + " " + one.name())
                                        .collect(Collectors.joining(", ")))));
    }

    /** Wiersz raportu lady: rejon albo jego rodzina. */
    private record CounterRow(String code, String name, List<CounterReport.Figures> values) {

        CounterReport.Figures of(int store) {
            return AssistantSalesReports.figures(values, store);
        }
    }

    private static final CounterReport.Figures NO_SALE = new CounterReport.Figures(null, null, null, null, null, null,
            null, null);

    /** Liczby sklepu; raport ma {@code null}, gdy sklep nie miał sprzedaży. */
    private static CounterReport.Figures figures(List<CounterReport.Figures> values, int store) {
        return values.get(store) == null ? NO_SALE : values.get(store);
    }

    /** Raport lady (mięso, garmaż, drób), także obok drugiego sklepu. */
    Opened counter(Scope scope) {
        AssistantReportRequest request = scope.request();
        checkPeriod(request);
        List<String> regions = regionCodes(request);
        CounterReport.Option other = otherStore(scope);
        CounterReport report = counters.report(scope.storeId(), scope.userId(), request.from(), request.to(), regions,
                other == null ? List.of() : List.of(other.id()));
        UriComponentsBuilder page = withPeriod(page("raport-lady"), request);
        regions.forEach(region -> page.queryParam("rejon", region));
        if (other != null) {
            page.queryParam("sklep", other.id());
        }
        List<CounterRow> rows = report.regions().stream().flatMap(region -> Stream.concat(
                Stream.of(new CounterRow(region.code(), region.name(), region.values())),
                region.families().stream().map(family -> new CounterRow(family.code(), family.name(),
                        family.values())))).toList();
        List<Col<CounterRow>> columns = new ArrayList<>(List.of(
                text("Dział", row -> department(row.code(), row.name())),
                money("Sprzedaż brutto", row -> row.of(0).saleValueGross()),
                money("Marża zł", row -> row.of(0).marginValue()),
                percent("Marża", row -> row.of(0).marginPercent()),
                percent("Udział", row -> row.of(0).sharePercent()),
                money("Straty", row -> row.of(0).lossValue())));
        CounterReport.Figures all = figures(report.total(), 0);
        List<Object> total = new ArrayList<>(total("Razem", money(all.saleValueGross()), money(all.marginValue()),
                all.marginPercent(), all.sharePercent(), money(all.lossValue())));
        if (other != null) {
            columns.add(money("Sprzedaż " + other.number(), row -> row.of(1).saleValueGross()));
            columns.add(percent("Marża " + other.number(), row -> row.of(1).marginPercent()));
            total.add(money(figures(report.total(), 1).saleValueGross()));
            total.add(figures(report.total(), 1).marginPercent());
        }
        return opened(scope, page, "Raport lady", details(scope.names(), regions,
                other == null ? null : "obok sklep " + other.number(), range(request)),
                fields("info", "marża po likwidacjach; pierwszy sklep w values to sklep osoby", "stores",
                        report.stores().stream().map(store -> store.number() + " " + store.name()).toList(), "total",
                        report.total().stream().map(AssistantSalesReports::counterFigures).toList(), "departments",
                        rows.stream().limit(SUMMARY_ROWS * 2L).map(row -> fields("code", row.code(), "name",
                                row.name(), "values", row.values().stream().map(AssistantSalesReports::counterFigures)
                                        .toList())).toList()),
                () -> table("Raport lady", rows, null, total, columns));
    }

    private static Object counterFigures(CounterReport.Figures figures) {
        return figures == null ? "brak sprzedaży" : fields("saleGross", money(figures.saleValueGross()), "marginValue", money(figures.marginValue()),
                "marginPercent", figures.marginPercent(), "losses", money(figures.lossValue()));
    }

    private record GratisRow(YearMonth month, GratisReportResponse.Region region) {
    }

    /** Przyjęte gratisy po miesiącach i rejonach; bez okresu bieżący miesiąc. */
    Opened gratis(Scope scope) {
        AssistantReportRequest request = scope.request();
        YearMonth now = YearMonth.now(StoreTime.ZONE);
        YearMonth to = request.to() == null ? now : YearMonth.from(request.to());
        YearMonth from = request.from() == null ? to : YearMonth.from(request.from());
        GratisReportResponse report = gratis.report(scope.storeId(), from, to);
        // Przy jednym miesiącu osobnej sumy może nie być: miesiąc jest sumą.
        GratisReportResponse.Tile tile = report.summary() != null ? report.summary() : report.months().getFirst();
        List<GratisRow> rows = tile.regions().stream().map(region -> new GratisRow(tile.from(), region)).toList();
        GratisReportResponse.Figures all = tile.total();
        String period = from.equals(to) ? month(from) : month(from) + " – " + month(to);
        return opened(scope, page("gratisy").queryParam("okres", "zakres").queryParam("od", from).queryParam("do", to)
                .queryParam("widok", "sklep"),
                "Gratisy", details(null, List.of(), period),
                fields("deliveries", tile.documentCount(), "gratisValue", money(all.gratisValue()), "forTrade",
                        money(all.tradeValue()), "forLosses", money(all.lossValue()), "percentOfSale",
                        all.gratisPercent(), "liquidations", money(all.liquidationValue()),
                        "lossesCoveredPercent", all.lossCoverPercent(), "documentsUntil",
                        report.documentsCoveredUntil(), "months", report.months().size() < 2 ? null
                                : report.months().stream().map(one -> fields("month", one.from().toString(),
                                        "gratisValue", money(one.total().gratisValue()))).toList(),
                        "regions", rows.stream().map(GratisRow::region).sorted(Comparator.comparing(
                                (GratisReportResponse.Region region) -> region.figures().gratisValue()).reversed())
                                .limit(SUMMARY_ROWS).map(region -> fields("code", region.code(), "name",
                                        region.name(), "gratisValue", money(region.figures().gratisValue()),
                                        "percentOfSale", region.figures().gratisPercent())).toList()),
                () -> table("Gratisy, " + period, rows, null, total("Razem", money(all.gratisValue()),
                        money(all.tradeValue()), money(all.lossValue()), money(all.saleValueGross()),
                        all.gratisPercent()), List.of(
                                text("Rejon", row -> department(row.region().code(), row.region().name())),
                                money("Gratisy", row -> row.region().figures().gratisValue()),
                                money("Za handel", row -> row.region().figures().tradeValue()),
                                money("Za straty", row -> row.region().figures().lossValue()),
                                money("Obrót brutto", row -> row.region().figures().saleValueGross()),
                                percent("Udział", row -> row.region().figures().gratisPercent()))));
    }

    private static String month(YearMonth month) {
        return "%02d.%d".formatted(month.getMonthValue(), month.getYear());
    }

    /** Wierność: udział zakupu z bazy i od dostawców DDD w obrocie; bez okresu od początku roku. */
    Opened loyalty(Scope given) {
        AssistantReportRequest asked = given.request();
        LocalDate to = asked.to() != null ? asked.to() : lastSale(given.storeId());
        Scope scope = given.with(asked.period(asked.from() != null ? asked.from() : to.withDayOfYear(1), to));
        AssistantReportRequest request = scope.request();
        checkPeriod(request);
        LoyaltyStatus report = loyalty.status(scope.storeId(), request.from(), request.to());
        LoyaltyStatus.Line all = report.lines().stream().filter(line -> line.kind() == LoyaltyStatus.Kind.TOTAL)
                .findFirst().orElse(null);
        List<LoyaltyStatus.Line> rows = report.lines().stream()
                .filter(line -> line.kind() != LoyaltyStatus.Kind.TOTAL).toList();
        return opened(scope, withPeriod(page("wiernosc"), request), "Wierność", details(null, List.of(),
                range(request)),
                fields("loyaltyPercent", all == null ? null : fraction(all.indexByCategory()), "officialPercent",
                        all == null ? null : fraction(all.officialIndex()), "basePurchase",
                        all == null ? null : money(all.basePurchase()), "dddPurchase",
                        all == null ? null : money(all.dddByCategory()), "salesAtCost",
                        all == null ? null : money(all.fifoSales()), "dddListLoaded", report.dddSuppliers() > 0,
                        "questionsToAnswer", report.questions().size(), "documentsUntil",
                        report.documentsCoveredUntil(), "info", "wierność = (zakup z bazy + DDD) / sprzedaż wg FIFO",
                        "departments", rows.stream().filter(line -> line.kind() == LoyaltyStatus.Kind.DEPARTMENT)
                                .map(AssistantSalesReports::loyaltyLine).toList(),
                        "lowestRegions", rows.stream().filter(line -> line.kind() == LoyaltyStatus.Kind.REGION
                                && line.indexByCategory() != null)
                                .sorted(Comparator.comparing(LoyaltyStatus.Line::indexByCategory)).limit(SUMMARY_ROWS)
                                .map(AssistantSalesReports::loyaltyLine).toList()),
                () -> table("Wierność", rows, null, all == null ? null : total("Razem", fraction(all.indexByCategory()),
                        money(all.basePurchase()), money(all.dddByCategory()), money(all.fifoSales())), List.of(
                                text("Dział", line -> department(line.code(), line.name())),
                                percent("Wierność", line -> fraction(line.indexByCategory())),
                                money("Zakup z bazy", LoyaltyStatus.Line::basePurchase),
                                money("DDD", LoyaltyStatus.Line::dddByCategory),
                                money("Sprzedaż wg FIFO", LoyaltyStatus.Line::fifoSales))));
    }

    private static Object loyaltyLine(LoyaltyStatus.Line line) {
        return fields("code", line.code(), "name", line.name(), "loyaltyPercent", fraction(line.indexByCategory()),
                "salesAtCost", money(line.fifoSales()));
    }

    /** 0,8312 → 83,12 (%). */
    private static BigDecimal fraction(BigDecimal value) {
        return value == null ? null : value.movePointRight(2).setScale(2, RoundingMode.HALF_UP);
    }

    private LocalDate lastSale(UUID storeId) {
        LocalDate last = sales.overview(storeId).lastSaleDate();
        LocalDate yesterday = LocalDate.now(StoreTime.ZONE).minusDays(1);
        return last != null && last.isBefore(yesterday) ? last : yesterday;
    }

    /** Dobrze się sprzedawało, a towaru brakuje, kończy się albo stan się nie zgadza. */
    Opened stockGaps(Scope scope) {
        AssistantReportRequest request = scope.request();
        StockGapKind kind = switch (AssistantReportRequest.text(request.view())) {
            case "running_out" -> StockGapKind.RUNNING_OUT;
            case "wrong_stock" -> StockGapKind.WRONG_STOCK;
            case "one_off" -> StockGapKind.ONE_OFF;
            default -> StockGapKind.MISSING;
        };
        StockGapReport report = stockGaps.report(scope.storeId(), new StockGapRequest(null, null, null,
                request.nomenclatures()));
        List<StockGapReport.Item> found = report.items().stream().filter(item -> item.kind() == kind)
                .sorted(Comparator.comparing(StockGapReport.Item::weeklyMargin,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        UriComponentsBuilder page = withCodes(page("braki"), request.nomenclatures());
        String param = switch (kind) {
            case MISSING -> null;
            case RUNNING_OUT -> "konczy-sie";
            case WRONG_STOCK -> "stan";
            case ONE_OFF -> "jednorazowe";
        };
        if (param != null) {
            page.queryParam("zakladka", param);
        }
        return opened(scope, page, "Braki towaru", details(scope.names(), request.nomenclatures(), label(kind)),
                fields("shown", label(kind), "articles", found.size(), "weeklyMarginAtRisk",
                        money(sum(found.stream().map(StockGapReport.Item::weeklyMargin).toList())), "otherTabs",
                        fields("missing", count(report, StockGapKind.MISSING), "running_out",
                                count(report, StockGapKind.RUNNING_OUT), "wrong_stock",
                                count(report, StockGapKind.WRONG_STOCK), "one_off",
                                count(report, StockGapKind.ONE_OFF)),
                        "stockFrom", report.stockReportGeneratedAt(), "lastSaleDate", report.lastSaleDate(),
                        "largest", found.stream().limit(SUMMARY_ROWS).map(item -> fields("itm8", item.itm8(), "name",
                                item.name(), "brand", item.brand(), "stock", item.stock(), "soldPerWeek",
                                item.typicalWeek(), "daysWithoutSale", item.silentDays(), "daysOfStockLeft",
                                item.coverDays(), "marginPerWeek", money(item.weeklyMargin()), "supplier",
                                item.supplierName(), "lastDelivery", item.lastDeliveryDate())).toList()),
                () -> table("Braki towaru: " + label(kind), found, StockGapReport.Item::itm8, null, List.of(
                        text("Artykuł", item -> article(item.itm8(), item.name(), item.brand())),
                        quantity("Stan", StockGapReport.Item::stock),
                        quantity("Zwykle na tydzień", StockGapReport.Item::typicalWeek),
                        day("Ostatnia sprzedaż", StockGapReport.Item::lastSale),
                        money("Marża na tydzień", StockGapReport.Item::weeklyMargin),
                        text("Dostawca", StockGapReport.Item::supplierName),
                        day("Ostatnia dostawa", StockGapReport.Item::lastDeliveryDate))));
    }

    private static long count(StockGapReport report, StockGapKind kind) {
        return report.items().stream().filter(item -> item.kind() == kind).count();
    }

    private static String label(StockGapKind kind) {
        return switch (kind) {
            case MISSING -> "brakuje";
            case RUNNING_OUT -> "kończy się";
            case WRONG_STOCK -> "stan do sprawdzenia";
            case ONE_OFF -> "jednorazowe";
        };
    }

    /** Kupowane w ostatnich miesiącach poza bazą, a dziś bez stanu i sprzedaży; bez pozycji już przydzielonych. */
    Opened missingAssortment(Scope scope) {
        AssistantReportRequest request = scope.request();
        long asked = request.from() == null ? MissingAssortmentService.DEFAULT_MONTHS
                : ChronoUnit.MONTHS.between(request.from(), LocalDate.now(StoreTime.ZONE).plusDays(1));
        int months = ASSORTMENT_MONTHS.stream().filter(option -> option >= asked).findFirst()
                .orElse(ASSORTMENT_MONTHS.getLast());
        MissingAssortmentReport report = assortment.report(scope.storeId(), new MissingAssortmentRequest(months, null,
                null, request.nomenclatures()));
        List<MissingAssortmentReport.Item> found = report.items().stream()
                .filter(item -> item.categoryId() == null && !item.shortDate())
                .sorted(Comparator.comparing(MissingAssortmentReport.Item::weeklyValue,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        UriComponentsBuilder page = page("brakujacy-asortyment");
        if (months != MissingAssortmentService.DEFAULT_MONTHS) {
            page.queryParam("okres", months);
        }
        return opened(scope, withCodes(page, request.nomenclatures()), "Brakujący asortyment",
                details(scope.names(), request.nomenclatures(), "zakupy z " + months + " mies.", "do sprawdzenia"),
                fields("articles", found.size(), "alreadySorted", report.items().size() - found.size(),
                        "withoutSaleDays", report.silentDays(), "stockFrom", report.stockReportGeneratedAt(),
                        "largest", found.stream().limit(SUMMARY_ROWS).map(item -> fields("itm8", item.itm8(), "name",
                                item.name(), "brand", item.brand(), "stock", item.stock(), "lastPurchase",
                                item.lastPurchaseDate(), "lastSale", item.lastSale(), "soldPerWeekInStock",
                                item.weeklyInStock(), "saleValuePerWeek", money(item.weeklyValue()), "supplier",
                                item.supplierName())).toList()),
                () -> table("Brakujący asortyment", found, MissingAssortmentReport.Item::itm8, null, List.of(
                        text("Artykuł", item -> article(item.itm8(), item.name(), item.brand())),
                        quantity("Stan", MissingAssortmentReport.Item::stock),
                        quantity("Na tydzień, gdy był", MissingAssortmentReport.Item::weeklyInStock),
                        money("Obrót na tydzień", MissingAssortmentReport.Item::weeklyValue),
                        day("Ostatni zakup", MissingAssortmentReport.Item::lastPurchaseDate),
                        price("Zakup netto", MissingAssortmentReport.Item::lastPurchasePrice),
                        text("Dostawca", MissingAssortmentReport.Item::supplierName))));
    }

    /** Kartoteka z filtrami: dział, słowa z nazwy, ostatni dostawca, stan. */
    Opened articleList(Scope scope) {
        AssistantReportRequest request = scope.request();
        String words = AssistantReportRequest.text(request.query());
        TurnoverSupplier supplier = AssistantReportRequest.text(request.supplier()).isEmpty() ? null
                : AssistantReports.supplier(turnover.suppliers(scope.storeId()), request.supplier());
        String stock = null;
        String param = null;
        String label = null;
        switch (AssistantReportRequest.text(request.view())) {
            case "in_stock" -> {
                stock = "POSITIVE";
                param = "plus";
                label = "stan na plusie";
            }
            case "zero" -> {
                stock = "ZERO";
                param = "zero";
                label = "stan zero";
            }
            case "negative" -> {
                stock = "NEGATIVE";
                param = "minus";
                label = "stan ujemny";
            }
            default -> {
            }
        }
        if (words.isEmpty() && supplier == null && stock == null && request.nomenclatures().isEmpty()) {
            throw ApiException.badRequest("Lista całej kartoteki jest za długa: podaj dział, słowa z nazwy (query), "
                    + "dostawcę albo stan (view)");
        }
        ArticleListReport report = articles.report(scope.storeId(), new ArticleListRequest(
                words.isEmpty() ? null : words, request.nomenclatures(), null,
                null, null, supplier == null ? null : List.of(supplier.code()), null, null,
                null, null, stock, null, null,
                null, null, null, null,
                null, null, null, null, null,
                null, null, null, null, null, null,
                null,
                null, null, null, null, null,
                null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null));
        UriComponentsBuilder page = withCodes(page("lista-artykulow"), request.nomenclatures());
        if (!words.isEmpty()) {
            page.queryParam("szukaj", words);
        }
        if (supplier != null) {
            page.queryParam("dostawca", supplier.code());
        }
        if (param != null) {
            page.queryParam("stan", param);
        }
        return opened(scope, page, "Lista artykułów", details(scope.names(), request.nomenclatures(),
                words.isEmpty() ? null : "„" + words + "”", supplier == null ? null : supplier.name(), label),
                fields("articles", report.itemCount(), "stockValueNet", money(report.stockValue()),
                        "stockValueGrossSale", money(report.stockSaleValue()), "stockFrom",
                        report.stockReportGeneratedAt(), "first", report.items().stream().limit(SUMMARY_ROWS)
                                .map(item -> fields("itm8", item.itm8(), "name", item.name(), "brand", item.brand(),
                                        "stock", item.stock(), "salePrice", item.salePrice(), "marginPercent",
                                        item.marginPercent())).toList()),
                () -> new Table(table("Lista artykułów", report.items(), ArticleListReport.Item::itm8, null, List.of(
                        text("Artykuł", item -> article(item.itm8(), item.name(), item.brand())),
                        quantity("Stan", ArticleListReport.Item::stock),
                        money("Cena", ArticleListReport.Item::salePrice),
                        percent("Marża", ArticleListReport.Item::marginPercent),
                        price("Zakup netto", ArticleListReport.Item::purchasePrice),
                        quantity("Rotacja", ArticleListReport.Item::rotation),
                        text("Dostawca", ArticleListReport.Item::lastSupplierName))).content(), report.itemCount()));
    }
}
