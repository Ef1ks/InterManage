package com.intermanage.backend.pricecheck.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.cadtop.dto.CadPrices;
import com.intermanage.backend.cadtop.service.CadPriceService;
import com.intermanage.backend.common.component.Margin;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.entity.PriceRoundingRule;
import com.intermanage.backend.dataentry.service.PriceRoundingService;
import com.intermanage.backend.leaflet.entity.PromoLeafletLine;
import com.intermanage.backend.leaflet.repository.PromoLeafletLineRepository;
import com.intermanage.backend.leaflet.repository.PromoLeafletLineRepository.ArticleLine;
import com.intermanage.backend.pricecheck.dto.ArticleMarginReport.PromoSource;
import com.intermanage.backend.pricecheck.dto.ArticleMarginReport.PurchaseSource;
import com.intermanage.backend.pricecheck.dto.ReportSupplier;
import com.intermanage.backend.pricecheck.dto.ShelfPriceReport;
import com.intermanage.backend.pricecheck.dto.ShelfPriceReport.CadencierSource;
import com.intermanage.backend.pricecheck.dto.ShelfPriceReport.Item;
import com.intermanage.backend.pricecheck.dto.ShelfPriceReport.Rule;
import com.intermanage.backend.pricecheck.entity.ReviewedReport;
import com.intermanage.backend.pricecheck.repository.ArticleMarginRepository.ArticleMargin;
import com.intermanage.backend.sales.entity.ArticleExclusionReport;
import com.intermanage.backend.sales.service.ReportArticleExclusionService;

/**
 * Ceny na półce: czy dzisiejsza cena na kasie każdego żyjącego artykułu (te same artykuły i ceny co w raporcie
 * artykułów z za niską marżą) trzyma regułę sklepu. Reguły po kolei, artykuł podlega pierwszej, która go dotyczy:
 * <ol>
 * <li>gazetka sklepu trwająca dziś: cena na półce musi być równa cenie z gazetki (rabat z gazetki liczy się od ceny
 * zwykłej); zgodna nie trafia do raportu, inna (taniej albo drożej) trafia;</li>
 * <li>cadencier (bieżąca lista sklepu z ceną z pliku TOP, bez niej CENA_CAD z kartoteki): cena na półce nie niższa niż
 * cena cadencier;</li>
 * <li>pozostałe: marża na cenie z półki (od sprzedaży brutto, ostatni zakup PZ albo kartoteka) nie niższa niż wymagana
 * na nomenklaturze o więcej niż {@code minGap} punktów.</li>
 * </ol>
 * Cena na półce to trwająca promocja (lista albo kasa), inaczej cena zwykła, więc za tania promocja sklepu też wpada.
 */
@Service
public class ShelfPriceService {

    /** Różnica do pół grosza to ta sama cena. */
    private static final BigDecimal SAME_PRICE = new BigDecimal("0.005");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal MINUS_ONE = BigDecimal.ONE.negate();
    private static final BigDecimal GROSZ = new BigDecimal("0.01");

    private final ArticleMarginService articleMargins;
    private final PromoLeafletLineRepository leafletLines;
    private final CadPriceService cadPrices;
    private final PriceRoundingService rounding;
    private final ReportExclusionService exclusions;
    private final ReportExcludedSupplierService reportSuppliers;
    private final ReportArticleExclusionService articleExclusions;

    public ShelfPriceService(ArticleMarginService articleMargins, PromoLeafletLineRepository leafletLines,
            CadPriceService cadPrices, PriceRoundingService rounding, ReportExclusionService exclusions,
            ReportExcludedSupplierService reportSuppliers, ReportArticleExclusionService articleExclusions) {
        this.articleMargins = articleMargins;
        this.leafletLines = leafletLines;
        this.cadPrices = cadPrices;
        this.rounding = rounding;
        this.exclusions = exclusions;
        this.reportSuppliers = reportSuppliers;
        this.articleExclusions = articleExclusions;
    }

    /** Cena z gazetki do porównania z pozycją gazetki (numer i okres). */
    private record LeafletPrice(BigDecimal price, String number, LocalDate from, LocalDate to) {
    }

    @Transactional(readOnly = true)
    public ShelfPriceReport report(UUID storeId, BigDecimal minGap) {
        if (minGap != null && (minGap.signum() < 0 || minGap.compareTo(HUNDRED) > 0)) {
            throw ApiException.badRequest("Odchylenie musi mieć od 0 do 100 punktów procentowych.");
        }
        BigDecimal gap = minGap != null ? minGap : BigDecimal.ZERO;
        ArticleMarginService.Context context = articleMargins.context(storeId, ArticleMarginService.Period.NONE,
                ArticleMarginService.Period.NONE);
        LocalDate today = context.today();
        List<ArticleMargin> rows = context.rows();

        Map<String, List<PromoLeafletLine>> leaflet = leafletLinesToday(storeId, rows, today);
        CadPrices cad = cadPrices.current(storeId,
                rows.stream().filter(ArticleMargin::getCadencierListed).map(ArticleMargin::getItm8).toList());
        List<PriceRoundingRule> roundingRules = rounding.active(storeId);

        List<String> excludedCodes = exclusions.codes(storeId, ReviewedReport.SHELF_PRICE);
        List<ReportSupplier> skippedSuppliers = reportSuppliers.active(storeId, ReviewedReport.SHELF_PRICE);
        Set<String> skippedCodes = new HashSet<>();
        skippedSuppliers.forEach(supplier -> skippedCodes.add(supplier.code()));
        // Oznaczone jako poprawione albo „zostaje” nie wracają do raportu, dopóki ktoś ich nie przywróci.
        Set<String> markedItm8s = articleExclusions.excludedItm8s(storeId, ArticleExclusionReport.SHELF_PRICE);
        int nomenclatureSkipped = 0;
        int supplierSkipped = 0;
        int leafletMatching = 0;
        int leafletWithoutPrice = 0;
        int roundingAccepted = 0;

        List<Item> items = new ArrayList<>();
        for (ArticleMargin article : rows) {
            if (markedItm8s.contains(article.getItm8())) {
                continue;
            }
            BigDecimal regular = article.getRegularPrice();
            BigDecimal promo = positive(article.getPromoPrice());
            BigDecimal shelf = promo != null ? promo : regular;
            if (shelf == null || shelf.signum() <= 0) {
                continue;
            }
            Item item;
            if (article.getLeaflet()) {
                // Cena z gazetki zastępuje cadencier i marżę: gazetka celowo bywa poniżej obu.
                List<LeafletPrice> prices = leaflet.getOrDefault(article.getItm8(), List.of()).stream()
                        .map(line -> leafletPrice(line, regular)).filter(price -> price.price() != null).toList();
                if (prices.isEmpty()) {
                    leafletWithoutPrice++;
                    continue;
                }
                if (prices.stream().anyMatch(price -> same(price.price(), shelf))) {
                    leafletMatching++;
                    continue;
                }
                LeafletPrice closest = prices.stream()
                        .min(Comparator.comparing(price -> price.price().subtract(shelf).abs())).orElseThrow();
                item = item(article, Rule.LEAFLET, shelf, context.required(), closest.price(), null, null, null,
                        closest);
            } else {
                CadPrices.Price top = article.getCadencierListed() ? cad.of(article.getItm8()) : null;
                BigDecimal topPrice = top != null ? positive(top.salePrice()) : null;
                BigDecimal cadencierPrice = topPrice != null ? topPrice : positive(article.getCadencierPrice());
                if (cadencierPrice != null) {
                    if (shelf.compareTo(cadencierPrice.subtract(SAME_PRICE)) >= 0) {
                        continue;
                    }
                    item = item(article, Rule.CADENCIER, shelf, context.required(), cadencierPrice, null,
                            topPrice != null ? CadencierSource.TOP : CadencierSource.CATALOG,
                            topPrice != null ? top.nrCad() : null, null);
                } else {
                    if (context.excluded().contains(article.getSupplierCode())) {
                        continue;
                    }
                    item = marginItem(article, shelf, context.required(), gap, roundingRules);
                    if (item == null) {
                        continue;
                    }
                    if (onlyRounding(roundingRules, shelf, item.minimumPrice())) {
                        roundingAccepted++;
                        continue;
                    }
                }
            }
            if (ReportExclusionService.matches(item.nomenclatureCode(), excludedCodes)) {
                nomenclatureSkipped++;
                continue;
            }
            if (item.supplierCode() != null && skippedCodes.contains(item.supplierCode())) {
                supplierSkipped++;
                continue;
            }
            items.add(item);
        }
        items.sort(Comparator.comparing(Item::rule)
                .thenComparing(Item::lostValue, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(item -> item.difference().abs(), Comparator.reverseOrder())
                .thenComparing(Item::itm8));
        return new ShelfPriceReport(today, gap, !context.required().isEmpty(), cad.nrCad(), cad.from(),
                leafletMatching, leafletWithoutPrice, roundingAccepted, context.withoutMargin(), excludedCodes, nomenclatureSkipped,
                skippedSuppliers, supplierSkipped, reportSuppliers.options(storeId), items);
    }

    /** Pozycje gazetek trwających dziś, po ITM8 artykułów, które według zapytania są dziś w gazetce. */
    private Map<String, List<PromoLeafletLine>> leafletLinesToday(UUID storeId, List<ArticleMargin> rows,
            LocalDate today) {
        String[] itm8s = rows.stream().filter(ArticleMargin::getLeaflet).map(ArticleMargin::getItm8)
                .toArray(String[]::new);
        if (itm8s.length == 0) {
            return Map.of();
        }
        List<ArticleLine> matches = leafletLines.findArticleLines(storeId, itm8s);
        Map<UUID, PromoLeafletLine> byId = new HashMap<>();
        leafletLines.findWithLeaflet(matches.stream().map(ArticleLine::getLineId).distinct().toList())
                .forEach(line -> byId.put(line.getId(), line));
        Map<String, List<PromoLeafletLine>> byItm8 = new HashMap<>();
        for (ArticleLine match : matches) {
            PromoLeafletLine line = byId.get(match.getLineId());
            if (line != null && !line.getDateFrom().isAfter(today) && !line.getDateTo().isBefore(today)) {
                byItm8.computeIfAbsent(match.getItm8(), key -> new ArrayList<>()).add(line);
            }
        }
        return byItm8;
    }

    /**
     * Cena z pozycji gazetki: kwota, a od -1 do 0 rabat od ceny zwykłej (-0,2 = -20%), do grosza. Pusta bez ceny
     * w pliku albo bez ceny zwykłej przy rabacie.
     */
    private static LeafletPrice leafletPrice(PromoLeafletLine line, BigDecimal regular) {
        BigDecimal value = line.getPrice();
        BigDecimal price = null;
        if (value != null && value.signum() > 0) {
            price = value.setScale(2, RoundingMode.HALF_UP);
        } else if (value != null && value.signum() < 0 && value.compareTo(MINUS_ONE) > 0 && regular != null
                && regular.signum() > 0) {
            price = regular.multiply(BigDecimal.ONE.add(value)).setScale(2, RoundingMode.HALF_UP);
        }
        String number = line.getLeaflet().getWeek() + "/" + line.getLeaflet().getYear();
        return new LeafletPrice(price, number, line.getDateFrom(), line.getDateTo());
    }

    /** Artykuł z marżą na cenie z półki poniżej wymaganej o więcej niż {@code gap}; {@code null}, gdy w normie. */
    private static Item marginItem(ArticleMargin article, BigDecimal shelf, RequiredMargins required,
            BigDecimal gap, List<PriceRoundingRule> roundingRules) {
        BigDecimal requiredMargin = required.of(article.getSupplierCode(), article.getNomenclatureCode());
        BigDecimal purchase = purchase(article);
        if (requiredMargin == null || requiredMargin.compareTo(HUNDRED) >= 0 || purchase == null
                || article.getVatRate() == null) {
            return null;
        }
        BigDecimal margin = LowMarginService.marginOf(shelf, article.getVatRate(), purchase);
        if (margin.compareTo(requiredMargin.subtract(gap)) >= 0) {
            return null;
        }
        BigDecimal minimum = Margin.salePrice(purchase, BigDecimal.valueOf(article.getVatRate()), requiredMargin, 2,
                RoundingMode.CEILING);
        if (minimum == null) {
            // Wymaganej marży nie da się osiągnąć przy tym VAT (np. 90% przy 23%): brak ceny minimalnej, jak przy 100%.
            return null;
        }
        return item(article, Rule.MARGIN, shelf, required, minimum, PriceRoundingService.round(roundingRules, minimum),
                null, null, null);
    }

    /**
     * Marża poniżej wymaganej tylko przez zaokrąglenie sklepu: cena na półce ma końcówkę z ustawień, a następna cena
     * z końcówką jest już nie niższa od wymaganej (25,99 przy wymaganych 26,05, gdy zaokrąglenie daje 26,99). Bez
     * przedziału zaokrąglenia dla ceny z półki nic nie wybaczamy.
     */
    public static boolean onlyRounding(List<PriceRoundingRule> rules, BigDecimal shelf, BigDecimal minimum) {
        PriceRoundingRule rule = rules.stream().filter(candidate -> candidate.covers(shelf)).findFirst().orElse(null);
        if (rule == null || rule.round(shelf).compareTo(shelf) != 0) {
            return false;
        }
        BigDecimal next = PriceRoundingService.round(rules, shelf.add(GROSZ));
        return next.compareTo(minimum) >= 0;
    }

    private static Item item(ArticleMargin article, Rule rule, BigDecimal shelf, RequiredMargins required,
            BigDecimal minimum, BigDecimal suggested, CadencierSource cadencierSource, String cadencierNumber,
            LeafletPrice leaflet) {
        BigDecimal purchase = purchase(article);
        boolean fromDelivery = positive(article.getLastPurchasePrice()) != null;
        Short vat = article.getVatRate();
        BigDecimal margin = purchase != null && vat != null ? LowMarginService.marginOf(shelf, vat, purchase) : null;
        BigDecimal promo = positive(article.getPromoPrice());
        BigDecimal difference = minimum.subtract(shelf);
        BigDecimal sold = article.getSoldQuantity();
        BigDecimal lost = difference.signum() > 0 && sold != null && sold.signum() > 0
                ? difference.multiply(sold).setScale(2, RoundingMode.HALF_UP)
                : null;
        return new Item(article.getItm8(), article.getEan(), article.getName(), article.getBrand(),
                article.getNomenclatureCode(), article.getRegionCode(), article.getSupplierCode(),
                article.getSupplierName(), vat != null ? BigDecimal.valueOf(vat) : null, rule, shelf,
                article.getRegularPrice(), promo, promo != null ? article.getPromoFrom() : null,
                promo != null ? article.getPromoTo() : null,
                promo != null && article.getPromoSource() != null ? PromoSource.valueOf(article.getPromoSource())
                        : null,
                purchase, purchase == null ? null : fromDelivery ? PurchaseSource.DELIVERY : PurchaseSource.CATALOG,
                purchase != null && fromDelivery ? article.getLastPurchaseDate() : null, margin,
                required.of(article.getSupplierCode(), article.getNomenclatureCode()), minimum,
                suggested != null ? suggested : minimum, difference, cadencierSource, cadencierNumber,
                leaflet != null ? leaflet.number() : null, leaflet != null ? leaflet.from() : null,
                leaflet != null ? leaflet.to() : null, sold, lost);
    }

    /** Cena zakupu: ostatnie przyjęcie PZ z roku, bez niego kartoteka; {@code null} bez żadnej. */
    private static BigDecimal purchase(ArticleMargin article) {
        BigDecimal delivered = positive(article.getLastPurchasePrice());
        BigDecimal purchase = delivered != null ? delivered : positive(article.getCatalogPurchasePrice());
        return purchase == null ? null : purchase.setScale(4, RoundingMode.HALF_UP);
    }

    private static BigDecimal positive(BigDecimal value) {
        return value != null && value.signum() > 0 ? value : null;
    }

    private static boolean same(BigDecimal a, BigDecimal b) {
        return a.subtract(b).abs().compareTo(SAME_PRICE) < 0;
    }
}
