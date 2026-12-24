package com.intermanage.backend.assistant.component;

import static com.intermanage.backend.assistant.component.ReportPage.SUMMARY_ROWS;
import static com.intermanage.backend.assistant.component.ReportPage.article;
import static com.intermanage.backend.assistant.component.ReportPage.date;
import static com.intermanage.backend.assistant.component.ReportPage.day;
import static com.intermanage.backend.assistant.component.ReportPage.details;
import static com.intermanage.backend.assistant.component.ReportPage.fields;
import static com.intermanage.backend.assistant.component.ReportPage.inCodes;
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
import static com.intermanage.backend.assistant.component.ReportPage.withCodes;
import static com.intermanage.backend.assistant.component.ReportPage.withPeriod;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import com.intermanage.backend.assistant.component.ReportPage.Col;
import com.intermanage.backend.assistant.component.ReportPage.Opened;
import com.intermanage.backend.assistant.component.ReportPage.Scope;
import com.intermanage.backend.assistant.dto.AssistantReportRequest;
import com.intermanage.backend.common.component.ReportPeriod;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.pricecheck.dto.ArticleMarginReport;
import com.intermanage.backend.pricecheck.dto.OverpaymentReport;
import com.intermanage.backend.pricecheck.dto.PriceCheckReport;
import com.intermanage.backend.pricecheck.dto.PurchasePriceComparison;
import com.intermanage.backend.pricecheck.dto.ShelfPriceReport;
import com.intermanage.backend.pricecheck.service.ArticleMarginService;
import com.intermanage.backend.pricecheck.service.OverpaymentService;
import com.intermanage.backend.pricecheck.service.PriceCheckService;
import com.intermanage.backend.pricecheck.service.PurchasePriceComparisonService;
import com.intermanage.backend.pricecheck.service.ShelfPriceService;
import com.intermanage.backend.promotion.dto.PromotionReport;
import com.intermanage.backend.promotion.dto.PromotionVerdict;
import com.intermanage.backend.promotion.service.PromotionReportService;

/** Raporty asystenta o cenach, marżach i promocjach. Zasady jak w {@link AssistantReports}. */
@Component
class AssistantPriceReports {

    private static final String ONLY_IN_SUMMARY = "raport obok nie ma filtra działów i pokazuje cały sklep; liczby tutaj "
            + "są tylko z pytanych działów";
    /** Okres raportu cen zakupu, gdy osoba go nie podała. */
    private static final int PURCHASE_PRICE_DAYS = 30;
    /** Okresy do wyboru w raporcie zakupu bazowego poza bazą; domyślny jest ostatni. */
    private static final List<Integer> OUTSIDE_BASE_DAYS = List.of(7, 14, 30);

    private final ArticleMarginService margins;
    private final ShelfPriceService shelfPrices;
    private final PriceCheckService priceCheck;
    private final OverpaymentService overpayments;
    private final PurchasePriceComparisonService purchasePrices;
    private final PromotionReportService promotions;

    AssistantPriceReports(ArticleMarginService margins, ShelfPriceService shelfPrices, PriceCheckService priceCheck,
            OverpaymentService overpayments, PurchasePriceComparisonService purchasePrices,
            PromotionReportService promotions) {
        this.margins = margins;
        this.shelfPrices = shelfPrices;
        this.priceCheck = priceCheck;
        this.overpayments = overpayments;
        this.purchasePrices = purchasePrices;
        this.promotions = promotions;
    }

    /** Promocje trwające dziś z marżą na cenie promocyjnej, od najniższej marży; bez artykułów z gazetki. */
    Opened currentPromotions(Scope scope) {
        AssistantReportRequest request = scope.request();
        ArticleMarginReport report = margins.currentPromotions(scope.storeId());
        UriComponentsBuilder page = page("aktualne-promocje");
        boolean negative = "negative".equals(request.view());
        if (negative) {
            page.queryParam("marza", "minus");
        }
        List<ArticleMarginReport.Item> found = report.items().stream()
                .filter(item -> inCodes(item.nomenclatureCode(), request.nomenclatures()))
                .filter(item -> !negative || item.promoMargin() != null && item.promoMargin().signum() < 0)
                .sorted(Comparator.comparing(ArticleMarginReport.Item::promoMargin,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        return opened(scope, page, "Aktualne promocje", details(scope.names(), request.nomenclatures(),
                negative ? "na minusie" : null, "trwające dziś"),
                fields("promotions", found.size(), "negativeMargin", found.stream()
                        .filter(item -> item.promoMargin() != null && item.promoMargin().signum() < 0).count(),
                        "leafletSkipped", report.leafletSkipped(), "info", info(request, "bez artykułów z gazetki"),
                        "lowestMargin", found.stream().limit(SUMMARY_ROWS).map(item -> fields("itm8", item.itm8(),
                                "name", item.name(), "brand", item.brand(), "regularPrice", item.salePrice(),
                                "promoPrice", item.promoPrice(), "from", item.promoFrom(), "to", item.promoTo(),
                                "promoMarginPercent", item.promoMargin(), "requiredMargin", item.requiredMargin(),
                                "sold3Months", item.soldQuantity())).toList()),
                () -> table("Aktualne promocje", found, ArticleMarginReport.Item::itm8, null, List.of(
                        text("Artykuł", item -> article(item.itm8(), item.name(), item.brand())),
                        money("Promocja", ArticleMarginReport.Item::promoPrice),
                        money("Cena zwykła", ArticleMarginReport.Item::salePrice),
                        day("Do", ArticleMarginReport.Item::promoTo),
                        percent("Marża", ArticleMarginReport.Item::promoMargin),
                        percent("Wymagana", ArticleMarginReport.Item::requiredMargin),
                        quantity("Sprzedane 3 mies.", ArticleMarginReport.Item::soldQuantity))));
    }

    private static String info(AssistantReportRequest request, String text) {
        return request.nomenclatures().isEmpty() ? text : text + "; " + ONLY_IN_SUMMARY;
    }

    /** Artykuły z marżą z aktualnych cen niższą od wymaganej, jeszcze niesprawdzone. */
    Opened articleMargins(Scope scope) {
        AssistantReportRequest request = scope.request();
        ArticleMarginReport report = margins.lowMargins(scope.storeId(), null, ArticleMarginService.Period.NONE,
                ArticleMarginService.Period.NONE);
        List<ArticleMarginReport.Item> found = report.items().stream().filter(item -> item.verification() == null)
                .filter(item -> inCodes(item.nomenclatureCode(), request.nomenclatures()))
                .sorted(Comparator.comparing(ArticleMarginReport.Item::soldQuantity,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        return opened(scope, page("marze-artykulow"), "Artykuły z za niską marżą",
                details(scope.names(), request.nomenclatures(), "ceny z dziś"),
                fields("requiredMarginsConfigured", report.marginsConfigured(), "minGapPoints", report.minGap(),
                        "articles", found.size(), "info", info(request, "bez artykułów już sprawdzonych"),
                        "bestSelling", found.stream().limit(SUMMARY_ROWS).map(item -> fields("itm8", item.itm8(),
                                "name", item.name(), "brand", item.brand(), "salePrice", item.salePrice(),
                                "purchasePrice", item.purchasePrice(), "marginPercent", item.marginPercent(),
                                "requiredMargin", item.requiredMargin(), "targetSalePrice", item.targetSalePrice(),
                                "sold3Months", item.soldQuantity())).toList()),
                () -> table("Artykuły z za niską marżą", found, ArticleMarginReport.Item::itm8, null, List.of(
                        text("Artykuł", item -> article(item.itm8(), item.name(), item.brand())),
                        percent("Marża", ArticleMarginReport.Item::marginPercent),
                        percent("Wymagana", ArticleMarginReport.Item::requiredMargin),
                        money("Cena", ArticleMarginReport.Item::salePrice),
                        money("Cena z wymaganą marżą", ArticleMarginReport.Item::targetSalePrice),
                        price("Zakup netto", ArticleMarginReport.Item::purchasePrice),
                        quantity("Sprzedane 3 mies.", ArticleMarginReport.Item::soldQuantity))));
    }

    /** Dzisiejsza cena na kasie łamie regułę sklepu: gazetka, cadencier albo wymagana marża. */
    Opened shelfPrices(Scope scope) {
        AssistantReportRequest request = scope.request();
        ShelfPriceReport.Rule rule = switch (AssistantReportRequest.text(request.view())) {
            case "leaflet" -> ShelfPriceReport.Rule.LEAFLET;
            case "cadencier" -> ShelfPriceReport.Rule.CADENCIER;
            case "margin" -> ShelfPriceReport.Rule.MARGIN;
            default -> null;
        };
        UriComponentsBuilder page = withCodes(page("ceny-na-polce"), request.nomenclatures());
        String label = null;
        if (rule != null) {
            page.queryParam("regula", switch (rule) {
                case LEAFLET -> "gazetka";
                case CADENCIER -> "cadencier";
                case MARGIN -> "marza";
            });
            label = label(rule);
        }
        ShelfPriceReport report = shelfPrices.report(scope.storeId(), null);
        List<ShelfPriceReport.Item> found = report.items().stream()
                .filter(item -> inCodes(item.nomenclatureCode(), request.nomenclatures()))
                .filter(item -> rule == null || item.rule() == rule)
                .sorted(Comparator.comparing(ShelfPriceReport.Item::lostValue,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        BigDecimal lost = money(sum(found.stream().map(ShelfPriceReport.Item::lostValue).toList()));
        return opened(scope, page, "Ceny na półce", details(scope.names(), request.nomenclatures(), label,
                "ceny z dziś"),
                fields("articles", found.size(), "lost3Months", lost, "byRule", fields(
                        "differentThanLeaflet", count(found, ShelfPriceReport.Rule.LEAFLET),
                        "belowCadencier", count(found, ShelfPriceReport.Rule.CADENCIER),
                        "belowRequiredMargin", count(found, ShelfPriceReport.Rule.MARGIN)),
                        "largest", found.stream().limit(SUMMARY_ROWS).map(item -> fields("itm8", item.itm8(), "name",
                                item.name(), "brand", item.brand(), "rule", label(item.rule()), "shelfPrice",
                                item.shelfPrice(), "shouldBe", target(item), "lost3Months", item.lostValue()))
                                .toList()),
                () -> table("Ceny na półce", found, ShelfPriceReport.Item::itm8, null, List.of(
                        text("Artykuł", item -> article(item.itm8(), item.name(), item.brand())),
                        text("Powód", item -> label(item.rule())),
                        money("Na półce", ShelfPriceReport.Item::shelfPrice),
                        money("Powinno być", AssistantPriceReports::target),
                        percent("Marża", ShelfPriceReport.Item::shelfMargin),
                        money("Utracone 3 mies.", ShelfPriceReport.Item::lostValue))));
    }

    private static BigDecimal target(ShelfPriceReport.Item item) {
        return item.suggestedPrice() != null ? item.suggestedPrice() : item.minimumPrice();
    }

    private static long count(List<ShelfPriceReport.Item> items, ShelfPriceReport.Rule rule) {
        return items.stream().filter(item -> item.rule() == rule).count();
    }

    private static String label(ShelfPriceReport.Rule rule) {
        return switch (rule) {
            case LEAFLET -> "inna niż w gazetce";
            case CADENCIER -> "poniżej cadencier";
            case MARGIN -> "poniżej wymaganej marży";
        };
    }

    private record OutsideBase(PriceCheckReport.Delivery delivery, PriceCheckReport.Line line) {
    }

    /** Artykuły z cadencier kupione poza bazą, bez przyjęć wyjaśnionych i usprawiedliwionych incydentem. */
    Opened outsideBase(Scope scope) {
        AssistantReportRequest request = scope.request();
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        long asked = request.from() == null ? PriceCheckService.PERIOD_DAYS
                : ChronoUnit.DAYS.between(request.from(), today) + 1;
        int days = OUTSIDE_BASE_DAYS.stream().filter(option -> option >= asked).findFirst()
                .orElse(OUTSIDE_BASE_DAYS.getLast());
        LocalDate since = today.minusDays(days - 1L);
        PriceCheckReport report = priceCheck.report(scope.storeId());
        List<OutsideBase> found = report.deliveries().stream()
                .filter(delivery -> delivery.review() == null && !delivery.afterIncident()
                        && !delivery.documentDate().toLocalDate().isBefore(since))
                .flatMap(delivery -> delivery.lines().stream()
                        .filter(line -> inCodes(line.regionCode(), regions(request)))
                        .map(line -> new OutsideBase(delivery, line)))
                .sorted(Comparator.comparing((OutsideBase one) -> loss(one.line()),
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        UriComponentsBuilder page = page("zakup-bazowy-poza-baza");
        if (days != OUTSIDE_BASE_DAYS.getLast()) {
            page.queryParam("okres", days);
        }
        return opened(scope, page, "Zakup bazowy poza bazą", details(scope.names(), request.nomenclatures(),
                "ostatnie " + days + " dni", "do wyjaśnienia"),
                fields("deliveries", found.stream().map(one -> one.delivery().id()).distinct().count(), "articleLines",
                        found.size(), "purchaseNet", money(sum(found.stream().map(one -> one.line().purchaseValue())
                                .toList())), "moreExpensiveThanBase", money(sum(found.stream()
                                        .map(one -> loss(one.line())).toList())),
                        "cadencierLoaded", report.cadencierCount() > 0, "documentsUntil",
                        report.documentsCoveredUntil(), "info", info(request, "artykuły z cadencier od innego dostawcy"),
                        "largest", found.stream().limit(SUMMARY_ROWS).map(one -> fields("date",
                                date(one.delivery().documentDate()), "supplier", one.delivery().supplierName(),
                                "delivery", one.delivery().number(), "itm8", one.line().itm8(), "name",
                                one.line().name(), "quantity", one.line().quantity(), "purchasePrice",
                                one.line().purchasePrice(), "basePurchasePrice", one.line().cadencierPurchasePrice(),
                                "marginPercent", one.line().marginPercent())).toList()),
                () -> table("Zakup bazowy poza bazą", found, one -> one.line().itm8(), null, List.of(
                        text("Artykuł", one -> article(one.line().itm8(), one.line().name(), one.line().brand())),
                        text("Dostawca", one -> one.delivery().supplierName()),
                        day("Przyjęcie", one -> date(one.delivery().documentDate())),
                        quantity("Ilość", one -> one.line().quantity()),
                        price("Zakup netto", one -> one.line().purchasePrice()),
                        price("W bazie", one -> one.line().cadencierPurchasePrice()),
                        percent("Marża", one -> one.line().marginPercent()))));
    }

    /** Linie przyjęć znają tylko rejon, więc pytana rodzina zawęża do swojego rejonu. */
    private static List<String> regions(AssistantReportRequest request) {
        return request.nomenclatures().stream().map(code -> code.substring(0, Math.min(2, code.length()))).distinct()
                .toList();
    }

    /** O ile drożej niż w bazie; {@code null} bez ceny bazy albo gdy nie było drożej. */
    private static BigDecimal loss(PriceCheckReport.Line line) {
        if (line.cadencierPurchasePrice() == null || line.purchasePrice() == null || line.quantity() == null) {
            return null;
        }
        BigDecimal difference = line.purchasePrice().subtract(line.cadencierPurchasePrice());
        return difference.signum() <= 0 ? null : difference.multiply(line.quantity());
    }

    private record Overpaid(OverpaymentReport.Delivery delivery, OverpaymentReport.Line line) {
    }

    /** Kupione drożej niż w poprzednich dostawach, jeszcze niewyjaśnione. */
    Opened overpayments(Scope scope) {
        AssistantReportRequest request = scope.request();
        OverpaymentReport report = overpayments.report(scope.storeId(), OverpaymentService.HISTORY_DAYS);
        List<Overpaid> found = report.deliveries().stream().filter(delivery -> delivery.review() == null)
                .flatMap(delivery -> delivery.lines().stream()
                        .filter(line -> inCodes(line.regionCode(), regions(request)))
                        .map(line -> new Overpaid(delivery, line)))
                .sorted(Comparator.comparing((Overpaid one) -> one.line().excessValue(),
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        BigDecimal excess = money(sum(found.stream().map(one -> one.line().excessValue()).toList()));
        return opened(scope, page("przeplacone-artykuly"), "Przepłacone artykuły", details(scope.names(),
                request.nomenclatures(), "ostatnie " + report.periodDays() + " dni", "do wyjaśnienia"),
                fields("deliveries", found.stream().map(one -> one.delivery().id()).distinct().count(), "articleLines",
                        found.size(), "overpaidTotal", excess, "thresholdPercent", report.thresholdPercent(),
                        "documentsUntil", report.documentsCoveredUntil(), "info",
                        info(request, "raport zawsze obejmuje ostatnie " + report.periodDays() + " dni"),
                        "largest", found.stream().limit(SUMMARY_ROWS).map(one -> fields("date",
                                date(one.delivery().documentDate()), "supplier", one.delivery().supplierName(),
                                "delivery", one.delivery().number(), "itm8", one.line().itm8(), "name",
                                one.line().name(), "quantity", one.line().quantity(), "purchasePrice",
                                one.line().purchasePrice(), "earlierPrice", one.line().referencePrice(),
                                "overpaidPercent", one.line().overpaidPercent(), "overpaid",
                                money(one.line().excessValue()))).toList()),
                () -> table("Przepłacone artykuły", found, one -> one.line().itm8(), null, List.of(
                        text("Artykuł", one -> article(one.line().itm8(), one.line().name(), one.line().brand())),
                        money("Przepłacono", one -> one.line().excessValue()),
                        text("Dostawca", one -> one.delivery().supplierName()),
                        day("Przyjęcie", one -> date(one.delivery().documentDate())),
                        quantity("Ilość", one -> one.line().quantity()),
                        price("Cena", one -> one.line().purchasePrice()),
                        price("Wcześniej", one -> one.line().referencePrice()),
                        percent("Drożej o", one -> one.line().overpaidPercent()))));
    }

    /** Ceny zakupu tego samego towaru w sklepach osoby: domyślnie te, które któryś sklep kupił drożej. */
    Opened purchasePrices(Scope given) {
        AssistantReportRequest asked = given.request();
        LocalDate to = asked.to() != null ? asked.to() : LocalDate.now(StoreTime.ZONE);
        Scope scope = given.with(asked.period(asked.from() != null ? asked.from()
                : to.minusDays(PURCHASE_PRICE_DAYS - 1L), to));
        AssistantReportRequest request = scope.request();
        String words = AssistantReportRequest.text(request.query());
        PurchasePriceComparison report = purchasePrices.report(scope.storeId(), scope.userId(),
                new PurchasePriceComparisonService.Request(request.from(), request.to(), null,
                        words.isEmpty() ? null : words, request.nomenclatures(),
                        PurchasePriceComparisonService.View.DIFFERENT, null,
                        PurchasePriceComparisonService.Cadencier.ALL,
                        PurchasePriceComparisonService.Suppliers.WITHOUT_SCAPR,
                        PurchasePriceComparisonService.Sort.SPREAD, 0, 100));
        if (report.stores().size() < 2) {
            throw ApiException.conflict("Ten raport porównuje kilka sklepów, a osoba ma dostęp tylko do jednego");
        }
        UriComponentsBuilder page = withCodes(withPeriod(page("ceny-zakupu-w-sklepach"), request),
                request.nomenclatures()).queryParam("sortuj", "roznica");
        if (!words.isEmpty()) {
            page.queryParam("szukaj", words);
        }
        List<Col<PurchasePriceComparison.Row>> columns = new ArrayList<>();
        columns.add(text("Artykuł", row -> article(row.ean(), row.name(), row.brand())));
        columns.add(percent("Różnica", PurchasePriceComparison.Row::spread));
        for (PurchasePriceComparison.Store store : report.stores()) {
            columns.add(price(store.number(), row -> cheapest(row, store)));
        }
        return opened(scope, page, "Ceny zakupu w sklepach", details(scope.names(), request.nomenclatures(),
                words.isEmpty() ? null : "„" + words + "”", range(request), "drożej w którymś sklepie"),
                fields("articles", report.total(), "info", "najniższa cena zakupu netto w okresie w każdym sklepie, bez "
                        + "zakupów z bazy; spreadPercent = o ile % najdroższy sklep przepłaca",
                        "largest", report.rows().stream().limit(SUMMARY_ROWS).map(row -> fields("name", row.name(),
                                "brand", row.brand(), "ean", row.ean(), "spreadPercent", row.spread(), "stores",
                                report.stores().stream().filter(store -> cheapest(row, store) != null)
                                        .map(store -> fields("store", store.number() + " " + store.name(), "price",
                                                cheapest(row, store))).toList())).toList()),
                () -> new ReportPage.Table(table("Ceny zakupu w sklepach", report.rows(), row -> row.cells().stream()
                        .filter(cell -> cell.storeId().equals(scope.storeId())).map(PurchasePriceComparison.Cell::itm8)
                        .filter(Objects::nonNull).findFirst().orElse(null), null, columns).content(), report.total()));
    }

    private static BigDecimal cheapest(PurchasePriceComparison.Row row, PurchasePriceComparison.Store store) {
        return row.cells().stream().filter(cell -> cell.storeId().equals(store.id()))
                .flatMap(cell -> cell.prices().stream()).filter(one -> !one.outlier())
                .map(PurchasePriceComparison.Price::price).findFirst().orElse(null);
    }

    /** Skuteczność promocji zakończonych w okresie: czy dały więcej marży, niż artykuł dałby bez nich. */
    Opened promotionResults(Scope scope) {
        AssistantReportRequest request = scope.request();
        ReportPage.checkPeriod(request);
        ReportPeriod.check(request.from(), request.to(), PromotionReportService.MAX_PERIOD_DAYS);
        PromotionVerdict verdict = switch (AssistantReportRequest.text(request.view())) {
            case "below_cost" -> PromotionVerdict.BELOW_COST;
            case "no_reaction" -> PromotionVerdict.NO_REACTION;
            case "too_deep" -> PromotionVerdict.TOO_DEEP;
            case "profitable" -> PromotionVerdict.PROFITABLE;
            default -> null;
        };
        UriComponentsBuilder page = withPeriod(page("promocje"), request);
        List<String> regions = regions(request);
        if (regions.size() == 1) {
            page.queryParam("rejon", regions.getFirst());
        }
        if (verdict != null) {
            page.queryParam("ocena", switch (verdict) {
                case BELOW_COST -> "ponizej-kosztu";
                case NO_REACTION -> "brak-reakcji";
                case TOO_DEEP -> "za-gleboka";
                case PROFITABLE -> "oplacalne";
                case NO_BASELINE -> "bez-porownania";
            });
        }
        PromotionReport report = promotions.report(scope.storeId(), request.from(), request.to());
        List<PromotionReport.Promotion> found = report.promotions().stream()
                .filter(one -> inCodes(one.regionCode(), regions))
                .filter(one -> verdict == null || one.verdict() == verdict)
                .sorted(Comparator.comparing(PromotionReport.Promotion::extraMargin,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        List<PromotionReport.Promotion> best = found.reversed().stream().filter(one -> one.extraMargin() != null
                && one.extraMargin().signum() > 0).limit(SUMMARY_ROWS / 2).toList();
        return opened(scope, page, "Skuteczność promocji", details(scope.names(), request.nomenclatures(),
                verdict == null ? null : label(verdict), "zakończone " + range(request)),
                fields("promotions", found.size(), "profitable", found.stream()
                        .filter(one -> one.verdict() == PromotionVerdict.PROFITABLE).count(), "extraMarginTotal",
                        money(sum(found.stream().map(PromotionReport.Promotion::extraMargin).toList())),
                        "lastSaleDate", report.lastSaleDate(), "info", "extraMargin = marża w promocji minus marża, "
                                + "którą artykuł dałby w tych dniach bez promocji; bez artykułów z gazetki",
                        "worst", found.stream().filter(one -> one.extraMargin() != null
                                && one.extraMargin().signum() < 0).limit(SUMMARY_ROWS)
                                .map(AssistantPriceReports::promotion).toList(),
                        "best", best.stream().map(AssistantPriceReports::promotion).toList()),
                () -> table("Skuteczność promocji", found, PromotionReport.Promotion::itm8, null, List.of(
                        text("Artykuł", one -> article(one.itm8(), one.name(), one.brand())),
                        text("Ocena", one -> label(one.verdict())),
                        money("Marża więcej", PromotionReport.Promotion::extraMargin),
                        day("Od", PromotionReport.Promotion::startDate),
                        day("Do", PromotionReport.Promotion::endDate),
                        money("Promocja", PromotionReport.Promotion::promoPrice),
                        money("Cena zwykła", PromotionReport.Promotion::regularPrice),
                        quantity("Sprzedane", PromotionReport.Promotion::quantity),
                        percent("Marża", PromotionReport.Promotion::marginPercent))));
    }

    private static Object promotion(PromotionReport.Promotion one) {
        return fields("itm8", one.itm8(), "name", one.name(), "brand", one.brand(), "from", one.startDate(), "to",
                one.endDate(), "regularPrice", one.regularPrice(), "promoPrice", one.promoPrice(), "quantity",
                one.quantity(), "timesMoreThanUsual", one.uplift(), "neededTimes", one.breakEvenUplift(),
                "extraMargin", money(one.extraMargin()), "verdict", label(one.verdict()));
    }

    private static String label(PromotionVerdict verdict) {
        return switch (verdict) {
            case PROFITABLE -> "opłacalna";
            case NO_REACTION -> "brak reakcji klientów";
            case TOO_DEEP -> "za głęboka obniżka";
            case BELOW_COST -> "poniżej kosztu";
            case NO_BASELINE -> "bez porównania";
        };
    }
}
