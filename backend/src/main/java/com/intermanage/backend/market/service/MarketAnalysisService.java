package com.intermanage.backend.market.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.service.StoreRankCheck;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.market.dto.HourlySalesReport;
import com.intermanage.backend.market.dto.TillPriceChangesReport;
import com.intermanage.backend.market.entity.MarketHour;
import com.intermanage.backend.market.entity.MarketPriceChange;
import com.intermanage.backend.market.entity.MarketReport;
import com.intermanage.backend.market.entity.MarketReportDay;
import com.intermanage.backend.market.repository.MarketHourRepository;
import com.intermanage.backend.market.repository.MarketPriceChangeRepository;
import com.intermanage.backend.market.repository.MarketPromoSaleRepository;
import com.intermanage.backend.market.repository.MarketReportDayRepository;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.entity.ProductCode;
import com.intermanage.backend.product.repository.ProductCodeRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.staff.component.ScheduleCalendar;

/** Raporty z danych programu kasowego Market: sprzedaż godzinowa i zmiany cen na kasie. */
@Service
@Transactional(readOnly = true)
public class MarketAnalysisService {

    /** Rodzina papierosów i wyrobów tytoniowych: cena jest na banderoli, kasjer poprawia ją przy starych paczkach. */
    static final String TOBACCO_FAMILY = "3901";
    /** Ta sama zmiana na tylu paragonach jednego dnia to już zła cena w systemie, a nie pojedynczy przypadek. */
    static final int FIX_RECEIPTS = 2;
    private static final int MAX_DAYS = 92;

    private final MarketReportDayRepository days;
    private final MarketHourRepository hours;
    private final MarketPriceChangeRepository changes;
    private final MarketPromoSaleRepository promos;
    private final ProductRepository products;
    private final ProductCodeRepository codes;
    private final StoreRankCheck ranks;

    public MarketAnalysisService(MarketReportDayRepository days, MarketHourRepository hours,
            MarketPriceChangeRepository changes, MarketPromoSaleRepository promos, ProductRepository products,
            ProductCodeRepository codes, StoreRankCheck ranks) {
        this.days = days;
        this.hours = hours;
        this.changes = changes;
        this.promos = promos;
        this.products = products;
        this.codes = codes;
        this.ranks = ranks;
    }

    // --- Sprzedaż godzinowa ---

    /** {@code previousDay} puste = ten sam dzień tygodnia tydzień wcześniej. */
    public HourlySalesReport hourly(UUID storeId, LocalDate day, LocalDate previousDay) {
        LocalDate before = previousDay == null ? day.minusWeeks(1) : previousDay;
        MarketReportDay report = imported(storeId, day);
        MarketReportDay previous = imported(storeId, before);
        Map<Integer, MarketHour> current = byHour(storeId, day, report);
        Map<Integer, MarketHour> earlier = byHour(storeId, before, previous);
        int until = report == null ? 0 : fullHours(report);
        if (previous != null) {
            until = Math.min(until, fullHours(previous));
        }
        Set<Integer> all = new TreeSet<>(current.keySet());
        all.addAll(earlier.keySet());
        List<HourlySalesReport.Row> rows = all.stream().map(hour -> {
            MarketHour now = current.get(hour);
            MarketHour then = earlier.get(hour);
            return new HourlySalesReport.Row(hour, now == null ? null : now.getCustomers(),
                    now == null ? null : now.getGross(), now == null ? null : basket(now.getGross(), now.getCustomers()),
                    then == null ? null : then.getCustomers(), then == null ? null : then.getGross(),
                    then == null ? null : basket(then.getGross(), then.getCustomers()));
        }).toList();
        return new HourlySalesReport(day, before, report == null ? null : report.getImportedAt(),
                report != null && report.isComplete(), previous != null, until, rows, totals(current, 24),
                totals(current, until), totals(earlier, until));
    }

    private MarketReportDay imported(UUID storeId, LocalDate day) {
        return days.findByStoreIdAndReportAndDay(storeId, MarketReport.HOURLY_SALES, day)
                .filter(row -> row.getImportedAt() != null).orElse(null);
    }

    /** Dzień pobrany w swoim trakcie ma całe tylko godziny sprzed pobrania. */
    private static int fullHours(MarketReportDay report) {
        var at = report.getImportedAt().atZone(StoreTime.ZONE);
        return at.toLocalDate().isAfter(report.getDay()) ? 24 : at.getHour();
    }

    private Map<Integer, MarketHour> byHour(UUID storeId, LocalDate day, MarketReportDay report) {
        return report == null ? Map.of()
                : hours.findByStoreIdAndDayOrderByHour(storeId, day).stream()
                        .collect(Collectors.toMap(hour -> (int) hour.getHour(), Function.identity()));
    }

    private static HourlySalesReport.Totals totals(Map<Integer, MarketHour> hours, int until) {
        List<MarketHour> counted = hours.values().stream().filter(hour -> hour.getHour() < until).toList();
        int customers = counted.stream().mapToInt(MarketHour::getCustomers).sum();
        BigDecimal gross = counted.stream().map(MarketHour::getGross).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new HourlySalesReport.Totals(customers, gross, basket(gross, customers));
    }

    private static BigDecimal basket(BigDecimal gross, int customers) {
        return customers == 0 ? null : gross.divide(BigDecimal.valueOf(customers), 2, RoundingMode.HALF_UP);
    }

    // --- Zmiany cen na kasie ---

    private record Change(String ean, BigDecimal before, BigDecimal after) {
    }

    private record ReceiptLine(LocalDate day, String till, String receipt, Change change, String method) {
    }

    public TillPriceChangesReport priceChanges(UUID storeId, UUID userId, LocalDate from, LocalDate to) {
        if (to.isBefore(from)) {
            throw ApiException.badRequest("Koniec okresu jest przed początkiem");
        }
        if (from.plusDays(MAX_DAYS).isBefore(to)) {
            throw ApiException.badRequest("Wybierz najwyżej 3 miesiące");
        }
        List<MarketPriceChange> manual = changes.findByStoreIdAndDayBetweenOrderBySoldAt(storeId, from, to);
        List<MarketPromoSaleRepository.Total> promoTotals = promos.findTotals(storeId, from, to);
        Map<String, Product> articles = articles(storeId, Stream.concat(manual.stream().map(MarketPriceChange::getEan),
                promoTotals.stream().map(MarketPromoSaleRepository.Total::getEan)).collect(Collectors.toSet()));

        Map<Boolean, List<MarketPriceChange>> byTobacco = manual.stream()
                .collect(Collectors.partitioningBy(row -> tobacco(articles.get(row.getEan()))));
        boolean cashiers = ranks.managerOrAbove(userId, storeId);
        Map<ReceiptLine, List<MarketPriceChange>> receiptLines = receiptLines(byTobacco.get(false));
        List<TillPriceChangesReport.Line> lines = receiptLines.values().stream().map(rows -> {
            MarketPriceChange first = rows.getFirst();
            return new TillPriceChangesReport.Line(first.getSoldAt(), first.getTill(), first.getReceipt(),
                    cashiers ? first.getCashierName() : null, first.getEan(), itm8(articles, first.getEan()),
                    first.getName(), sum(rows, MarketPriceChange::getQuantity), first.getPriceBefore(),
                    first.getPriceAfter(), sum(rows, MarketPriceChange::getValue), first.getMethod());
        }).sorted(Comparator.comparing((TillPriceChangesReport.Line line) -> line.value().abs()).reversed()
                .thenComparing(TillPriceChangesReport.Line::soldAt)).toList();
        List<TillPriceChangesReport.Promo> promoRows = promoTotals.stream()
                .map(total -> new TillPriceChangesReport.Promo(total.getEan(), itm8(articles, total.getEan()),
                        total.getName(), total.getChanges(), total.getQuantity(), total.getAmount())).toList();
        return new TillPriceChangesReport(from, to, cashiers, missingDays(storeId, from, to), lines.size(),
                sum(byTobacco.get(false), MarketPriceChange::getValue), receiptLines(byTobacco.get(true)).size(),
                fixes(receiptLines, articles), lines,
                promoRows.stream().mapToLong(TillPriceChangesReport.Promo::changes).sum(),
                promoRows.stream().map(TillPriceChangesReport.Promo::value).reduce(BigDecimal.ZERO, BigDecimal::add),
                promoRows);
    }

    private static Map<ReceiptLine, List<MarketPriceChange>> receiptLines(List<MarketPriceChange> rows) {
        return rows.stream().collect(Collectors.groupingBy(row -> new ReceiptLine(row.getDay(), row.getTill(),
                row.getReceipt(), new Change(row.getEan(), row.getPriceBefore(), row.getPriceAfter()), row.getMethod()),
                LinkedHashMap::new, Collectors.toList()));
    }

    private List<TillPriceChangesReport.Fix> fixes(Map<ReceiptLine, List<MarketPriceChange>> receiptLines,
            Map<String, Product> articles) {
        Map<Change, List<ReceiptLine>> byChange = receiptLines.keySet().stream()
                .collect(Collectors.groupingBy(ReceiptLine::change, LinkedHashMap::new, Collectors.toList()));
        List<TillPriceChangesReport.Fix> fixes = new ArrayList<>();
        byChange.forEach((change, receipts) -> {
            boolean repeated = receipts.stream()
                    .collect(Collectors.groupingBy(ReceiptLine::day, Collectors.counting())).values().stream()
                    .anyMatch(count -> count >= FIX_RECEIPTS);
            if (!repeated) {
                return;
            }
            List<MarketPriceChange> rows = receipts.stream().flatMap(line -> receiptLines.get(line).stream()).toList();
            Product article = articles.get(change.ean());
            BigDecimal current = currentPrice(article);
            fixes.add(new TillPriceChangesReport.Fix(change.ean(), article == null ? null : article.getItm8(),
                    rows.getFirst().getName(), change.before(), change.after(), receipts.size(),
                    (int) rows.stream().map(MarketPriceChange::getCashierNumber).distinct().count(),
                    sum(rows, MarketPriceChange::getQuantity), sum(rows, MarketPriceChange::getValue),
                    receipts.stream().map(ReceiptLine::day).max(Comparator.naturalOrder()).orElseThrow(), current,
                    current != null && current.compareTo(change.after()) == 0));
        });
        fixes.sort(Comparator.comparing(TillPriceChangesReport.Fix::corrected)
                .thenComparing(Comparator.comparingInt(TillPriceChangesReport.Fix::receipts).reversed()));
        return fixes;
    }

    private static BigDecimal currentPrice(Product article) {
        if (article == null) {
            return null;
        }
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        boolean promotion = article.getPromoPrice() != null && article.getPromoFrom() != null
                && article.getPromoTo() != null && !today.isBefore(article.getPromoFrom())
                && !today.isAfter(article.getPromoTo());
        return promotion ? article.getPromoPrice() : article.getSalePrice();
    }

    private static boolean tobacco(Product article) {
        return article != null && Stream.of(article.getSubfamilyCode(), article.getFamilyCode())
                .anyMatch(code -> code != null && code.startsWith(TOBACCO_FAMILY));
    }

    private static String itm8(Map<String, Product> articles, String ean) {
        Product article = articles.get(ean);
        return article == null ? null : article.getItm8();
    }

    private static BigDecimal sum(List<MarketPriceChange> rows, Function<MarketPriceChange, BigDecimal> value) {
        return rows.stream().map(value).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private List<LocalDate> missingDays(UUID storeId, LocalDate from, LocalDate to) {
        Set<LocalDate> imported = days.findByStoreIdAndReportAndDayBetween(storeId, MarketReport.PRICE_CHANGES, from, to)
                .stream().filter(day -> day.getImportedAt() != null).map(MarketReportDay::getDay)
                .collect(Collectors.toSet());
        return from.datesUntil(to.plusDays(1))
                .filter(day -> !imported.contains(day) && !ScheduleCalendar.isClosed(day)).toList();
    }

    /** Artykuły po kodzie z kasy: główny EAN z kartoteki albo kod z multikodów; zera na początku bywają różne. */
    private Map<String, Product> articles(UUID storeId, Collection<String> eans) {
        if (eans.isEmpty()) {
            return Map.of();
        }
        Set<String> variants = new HashSet<>();
        for (String ean : eans) {
            variants.add(ean);
            variants.add(key(ean));
            variants.add("0".repeat(Math.max(0, 13 - ean.length())) + ean);
        }
        Map<String, Product> byKey = new HashMap<>();
        Map<String, String> itm8ByKey = new HashMap<>();
        for (ProductCode code : codes.findCurrentByEans(storeId, variants)) {
            itm8ByKey.put(key(code.getEan()), code.getItm8());
        }
        Map<String, Product> byItm8 = itm8ByKey.isEmpty() ? Map.of()
                : products.findByStoreIdAndItm8In(storeId, new HashSet<>(itm8ByKey.values())).stream()
                        .collect(Collectors.toMap(Product::getItm8, Function.identity(), (first, second) -> first));
        itm8ByKey.forEach((ean, itm8) -> {
            if (byItm8.containsKey(itm8)) {
                byKey.put(ean, byItm8.get(itm8));
            }
        });
        products.findByStoreIdAndEanIn(storeId, variants).forEach(product -> byKey.put(key(product.getEan()), product));
        Map<String, Product> result = new HashMap<>();
        for (String ean : eans) {
            Product product = byKey.get(key(ean));
            if (product != null) {
                result.put(ean, product);
            }
        }
        return result;
    }

    private static String key(String ean) {
        return ean.replaceFirst("^0+", "");
    }
}
