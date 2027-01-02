package com.intermanage.backend.sales.controller;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.mea.dto.ArticleMeaResponse;
import com.intermanage.backend.mea.service.MeaArticleService;
import com.intermanage.backend.nomenclature.dto.NomenclatureOption;
import com.intermanage.backend.product.dto.ArticleCodesResponse;
import com.intermanage.backend.product.service.ArticleCodesService;
import com.intermanage.backend.sales.dto.ComparisonChange;
import com.intermanage.backend.sales.dto.SalesScope;
import com.intermanage.backend.sales.dto.ArticleDeliveryResponse;
import com.intermanage.backend.sales.dto.ArticleProtocolResponse;
import com.intermanage.backend.sales.dto.ArticleRowsPage;
import com.intermanage.backend.sales.dto.DeliCostsOverview;
import com.intermanage.backend.sales.dto.SalesArticleResponse;
import com.intermanage.backend.sales.dto.SalesComparisonResponse;
import com.intermanage.backend.sales.dto.SalesPromotionShare;
import com.intermanage.backend.sales.dto.SalesHistoryResponse;
import com.intermanage.backend.sales.dto.SalesReportsOverview;
import com.intermanage.backend.sales.service.DeliCostReportService;
import com.intermanage.backend.sales.service.SalesReportService;

/** Raporty sprzedaży sklepu (kafelki w narzędziu Raporty). */
@RestController
@RequestMapping("/api/stores/{storeId}/reports")
public class SalesReportController {

    /**
     * Zakres sprzedaży i dane artykułu to karta artykułu ({@link Access#ARTICLE_STATS}): widzą ją też Magazyn i
     * Wprowadzanie danych; wykres sprzedaży z tymi uprawnieniami tylko dla artykułu, nie dla nomenklatury i sklepu.
     */
    private static final String ARTICLE_VIEW = Access.ARTICLE_STATS;

    /** Wyniki sklepu na pulpicie ({@code DASHBOARD}): tylko sprzedaż całego sklepu, bez artykułu i nomenklatury. */
    private static final String DASHBOARD_STORE_HISTORY =
            "(hasAuthority('DASHBOARD:VIEW') or hasAuthority('STORE_RESULTS:VIEW')) and #itm8 == null"
            + " and #parent == null and !#unassigned and (#nomenclatures == null or #nomenclatures.isEmpty())";

    /**
     * Wyniki sklepów ({@code STORE_RESULTS}): kafelki sum porównania całego sklepu (sprzedaż, promocje, zakup FIFO),
     * bez rozwijania nomenklatury i bez porównania z innym sklepem.
     */
    private static final String STORE_RESULTS_TOTALS = "hasAuthority('STORE_RESULTS:VIEW')"
            + " and (#parent == null or #parent.isEmpty()) and !#unassigned"
            + " and (#nomenclatures == null or #nomenclatures.isEmpty()) and #compareStore == null";
    private static final String STORE_RESULTS_PROMOTIONS = "hasAuthority('STORE_RESULTS:VIEW')"
            + " and (#nomenclatures == null or #nomenclatures.isEmpty())";

    private final SalesReportService salesReportService;
    private final DeliCostReportService deliCostReportService;
    private final ArticleCodesService articleCodesService;
    private final MeaArticleService meaArticleService;

    public SalesReportController(SalesReportService salesReportService,
            DeliCostReportService deliCostReportService, ArticleCodesService articleCodesService,
            MeaArticleService meaArticleService) {
        this.salesReportService = salesReportService;
        this.deliCostReportService = deliCostReportService;
        this.articleCodesService = articleCodesService;
        this.meaArticleService = meaArticleService;
    }

    /** Za jakie dni jest sprzedaż i z kiedy jest najnowszy raport (też wyniki sklepu na pulpicie). */
    @GetMapping
    @PreAuthorize("(" + Access.ARTICLE_STATS_AUTHORITIES + " or hasAuthority('DASHBOARD:VIEW')"
            + " or hasAuthority('STORE_RESULTS:VIEW')) and " + Access.STORE)
    public SalesReportsOverview overview(@PathVariable UUID storeId) {
        return salesReportService.overview(storeId);
    }

    /**
     * Porównanie sprzedaży dwóch okresów na jednym poziomie nomenklatury: bez {@code parent} rejony, z kodem rejonu
     * rodziny, rodziny podrodziny, podrodziny artykuły; {@code unassigned=true} artykuły bez nomenklatury.
     * {@code nomenclatures} (powtarzane, kody dowolnego poziomu) zawęża porównanie do wybranych pozycji.
     * {@code compareStore} dokłada do każdego wiersza aktualną sprzedaż drugiego sklepu (swojego albo
     * zaprzyjaźnionego, lista jak w raporcie lady). {@code change} ({@code DECLINE}, {@code GROWTH}) zostawia tylko
     * artykuły ze spadkiem albo wzrostem, a pozycje nomenklatury sumują tylko je. {@code scope} ({@code PROMOTION},
     * {@code REGULAR}) zostawia w wierszach sprzedaż z dni promocji albo całość bez niej.
     */
    @GetMapping("/sales-comparison")
    @PreAuthorize("(hasAnyAuthority('REPORT_COMPARISON:VIEW', 'REPORT_DELI_COSTS:VIEW') or (" + STORE_RESULTS_TOTALS + ")) and " + Access.STORE)
    public SalesComparisonResponse salesComparison(@PathVariable UUID storeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate previousFrom,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate previousTo,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate currentFrom,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate currentTo,
            @RequestParam(required = false) String parent,
            @RequestParam(defaultValue = "false") boolean unassigned,
            @RequestParam(required = false) List<String> nomenclatures,
            @RequestParam(required = false) UUID compareStore,
            @RequestParam(defaultValue = "ALL") ComparisonChange change,
            @RequestParam(defaultValue = "ALL") SalesScope scope,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return salesReportService.compare(storeId, previousFrom, previousTo, currentFrom, currentTo, parent,
                unassigned, nomenclatures, compareStore, principal.getId(), change, scope);
    }

    /** Sprzedaż brutto z dni promocji w obu okresach porównania (kafelek nad tabelą). */
    @GetMapping("/sales-comparison/promotions")
    @PreAuthorize("(hasAnyAuthority('REPORT_COMPARISON:VIEW', 'REPORT_DELI_COSTS:VIEW') or (" + STORE_RESULTS_PROMOTIONS + ")) and " + Access.STORE)
    public SalesPromotionShare salesComparisonPromotions(@PathVariable UUID storeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate previousFrom,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate previousTo,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate currentFrom,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate currentTo,
            @RequestParam(required = false) List<String> nomenclatures) {
        return salesReportService.promotionShare(storeId, previousFrom, previousTo, currentFrom, currentTo,
                nomenclatures);
    }

    /** Nomenklatura sklepu do filtrów i wyborów: słownik, widzi ją każdy z dostępem do sklepu. */
    @GetMapping("/nomenclatures")
    @PreAuthorize(Access.STORE)
    public List<NomenclatureOption> nomenclatures(@PathVariable UUID storeId) {
        return salesReportService.nomenclatures(storeId);
    }

    /**
     * Sprzedaż dzień po dniu do wykresu: artykułu ({@code itm8}) albo pozycji nomenklatury ({@code parent}, pusty =
     * cały sklep, {@code unassigned=true} = bez nomenklatury), z tym samym filtrem {@code nomenclatures} co porównanie.
     */
    @GetMapping("/sales-history")
    @PreAuthorize("(hasAuthority('SALES:VIEW') or (" + Access.ARTICLE_STATS_AUTHORITIES + " and #itm8 != null)"
            + " or (" + DASHBOARD_STORE_HISTORY + ")) and " + Access.STORE)
    public SalesHistoryResponse salesHistory(@PathVariable UUID storeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String itm8,
            @RequestParam(required = false) String parent,
            @RequestParam(defaultValue = "false") boolean unassigned,
            @RequestParam(required = false) List<String> nomenclatures) {
        return salesReportService.history(storeId, from, to, itm8, parent, unassigned, nomenclatures);
    }

    /** Artykuł z kartoteki: dane, ceny, stan i rotacja z ostatniego raportu kartoteki. */
    @GetMapping("/articles/{itm8}")
    @PreAuthorize(ARTICLE_VIEW)
    public SalesArticleResponse article(@PathVariable UUID storeId, @PathVariable String itm8) {
        return salesReportService.article(storeId, itm8);
    }

    /** Kody artykułu: EAN-y z kartoteki, par z raportów i multikodów oraz inne artykuły z tymi samymi kodami. */
    @GetMapping("/articles/{itm8}/codes")
    @PreAuthorize(ARTICLE_VIEW)
    public ArticleCodesResponse articleCodes(@PathVariable UUID storeId, @PathVariable String itm8) {
        return articleCodesService.codes(storeId, itm8);
    }

    /** Ostatnie dostawy artykułu (przyjęcia PZ): ilość i cena zakupu, od najnowszej. */
    @GetMapping("/articles/{itm8}/deliveries")
    @PreAuthorize(ARTICLE_VIEW)
    public List<ArticleDeliveryResponse> articleDeliveries(@PathVariable UUID storeId, @PathVariable String itm8) {
        return salesReportService.deliveries(storeId, itm8);
    }

    /**
     * Strona dostaw artykułu w karcie: {@code limit} wierszy od {@code offset}, sortowanie {@code sort} (date, number,
     * supplier, quantity, price, value) i wyszukiwanie {@code query} po numerze i dostawcy.
     */
    @GetMapping("/articles/{itm8}/deliveries/page")
    @PreAuthorize(ARTICLE_VIEW)
    public ArticleRowsPage<ArticleDeliveryResponse> articleDeliveryPage(@PathVariable UUID storeId,
            @PathVariable String itm8, @RequestParam(required = false) String query,
            @RequestParam(required = false) String sort, @RequestParam(defaultValue = "desc") String direction,
            @RequestParam(defaultValue = "0") int offset, @RequestParam(defaultValue = "15") int limit) {
        return salesReportService.deliveryPage(storeId, itm8, query, sort, !"asc".equals(direction), offset, limit);
    }

    /** Strona protokołów artykułu w karcie, jak dostawy; {@code sort}: date, type, number, quantity. */
    @GetMapping("/articles/{itm8}/protocols/page")
    @PreAuthorize(ARTICLE_VIEW)
    public ArticleRowsPage<ArticleProtocolResponse> articleProtocolPage(@PathVariable UUID storeId,
            @PathVariable String itm8, @RequestParam(required = false) String query,
            @RequestParam(required = false) String sort, @RequestParam(defaultValue = "desc") String direction,
            @RequestParam(defaultValue = "0") int offset, @RequestParam(defaultValue = "15") int limit) {
        return salesReportService.protocolPage(storeId, itm8, query, sort, !"asc".equals(direction), offset, limit);
    }

    /** Gazetki MEA artykułu, które trwają albo dopiero będą: okres, rozrzuty i zamówione kartony. */
    @GetMapping("/articles/{itm8}/mea")
    @PreAuthorize(ARTICLE_VIEW)
    public List<ArticleMeaResponse> articleMea(@PathVariable UUID storeId, @PathVariable String itm8) {
        return meaArticleService.upcoming(storeId, itm8);
    }

    /** Poprzednie gazetki MEA artykułu z zamówieniem (z aplikacji albo z eMEA): kartony na rozrzuty. */
    @GetMapping("/articles/{itm8}/mea/history")
    @PreAuthorize(ARTICLE_VIEW)
    public List<ArticleMeaResponse> articleMeaHistory(@PathVariable UUID storeId, @PathVariable String itm8) {
        return meaArticleService.history(storeId, itm8);
    }

    /** Ostatnie protokoły artykułu inne niż przyjęcia i korekty: rodzaj, data i ilość, od najnowszego. */
    @GetMapping("/articles/{itm8}/protocols")
    @PreAuthorize(ARTICLE_VIEW)
    public List<ArticleProtocolResponse> articleProtocols(@PathVariable UUID storeId, @PathVariable String itm8) {
        return salesReportService.protocols(storeId, itm8);
    }

    /** Skąd są koszty garmażu: najnowszy raport dokumentów i do którego dnia sięgają wgrane raporty. */
    @GetMapping("/deli-costs")
    @PreAuthorize("hasAnyAuthority('REPORT_COMPARISON:VIEW', 'REPORT_DELI_COSTS:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    public DeliCostsOverview deliCosts(@PathVariable UUID storeId) {
        return deliCostReportService.overview(storeId);
    }

    /**
     * Koszty garmażu: porównanie sprzedaży rejonu 36 z wartością protokołów reprezentacji w miejscu zakupu FIFO
     * (koszt i marża tylko przy całym garmażu). {@code parent} jak w porównaniu sprzedaży, w obrębie rejonu 36.
     */
    @GetMapping("/deli-comparison")
    @PreAuthorize("hasAnyAuthority('REPORT_COMPARISON:VIEW', 'REPORT_DELI_COSTS:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    public SalesComparisonResponse deliComparison(@PathVariable UUID storeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate previousFrom,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate previousTo,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate currentFrom,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate currentTo,
            @RequestParam(required = false) String parent) {
        return deliCostReportService.compare(storeId, previousFrom, previousTo, currentFrom, currentTo, parent);
    }

    /** Wykres w raporcie kosztów garmażu: przy całym garmażu z kosztem protokołów reprezentacji z dnia. */
    @GetMapping("/deli-history")
    @PreAuthorize("hasAnyAuthority('REPORT_COMPARISON:VIEW', 'REPORT_DELI_COSTS:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    public SalesHistoryResponse deliHistory(@PathVariable UUID storeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String itm8,
            @RequestParam(required = false) String parent) {
        return deliCostReportService.history(storeId, from, to, itm8, parent);
    }
}
