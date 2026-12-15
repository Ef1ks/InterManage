package com.intermanage.backend.sales.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.pricecheck.service.PriceCheckService;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.sales.component.InStockSales;
import com.intermanage.backend.sales.dto.InStockRotationResponse;
import com.intermanage.backend.sales.repository.MissingAssortmentRepository;
import com.intermanage.backend.sales.repository.MissingAssortmentRepository.DaySale;
import com.intermanage.backend.sales.repository.MissingAssortmentRepository.DeliveryDay;
import com.intermanage.backend.sales.repository.StockGapRepository;

/**
 * Rotacja tygodniowa liczona tylko z dni, w których towar był na stanie ({@link InStockSales}): średnia z całego
 * okresu zaniża sprzedaż artykułu, którego długo nie było. Wspólna dla brakującego asortymentu i okna zamówienia.
 */
@Service
public class InStockRotationService {

    /** Z ilu dni wstecz odtwarzamy okresy na stanie. */
    static final int HISTORY_DAYS = 365;

    private final MissingAssortmentRepository report;
    private final StockGapRepository stockGaps;
    private final ProductRepository products;

    public InStockRotationService(MissingAssortmentRepository report, StockGapRepository stockGaps,
            ProductRepository products) {
        this.report = report;
        this.stockGaps = stockGaps;
        this.products = products;
    }

    /** Stan z kartoteki i rotacja na stanie dla artykułów {@code itm8s}, w ich kolejności. */
    @Transactional(readOnly = true)
    public List<InStockRotationResponse> rotation(UUID storeId, List<String> itm8s) {
        List<String> unique = List.copyOf(new LinkedHashSet<>(itm8s));
        LocalDate lastSaleDate = stockGaps.findLastSaleDate(storeId).orElse(null);
        Map<String, InStockSales.Result> inStock = compute(storeId, unique, lastSaleDate);
        Map<String, Product> byItm8 = products.findByStoreIdAndItm8In(storeId, unique).stream()
                .collect(Collectors.toMap(Product::getItm8, Function.identity(), (a, b) -> a));
        return unique.stream().map(itm8 -> {
            Product product = byItm8.get(itm8);
            InStockSales.Result result = inStock.get(itm8);
            return new InStockRotationResponse(itm8, product != null ? product.getStock() : null,
                    result != null ? result.weekly() : null, result != null ? result.days() : null);
        }).toList();
    }

    /** Sprzedaż w dniach na stanie z ostatniego roku do {@code lastSaleDate}; artykuł bez takich dni nie ma wpisu. */
    public Map<String, InStockSales.Result> compute(UUID storeId, Collection<String> itm8s, LocalDate lastSaleDate) {
        Map<String, InStockSales.Result> result = new HashMap<>();
        history(storeId, itm8s, lastSaleDate).forEach((itm8, history) -> {
            InStockSales.Result total = history.total();
            if (total != null) {
                result.put(itm8, total);
            }
        });
        return result;
    }

    /** Sprzedaż po każdej dostawie z ostatniego roku; artykuł bez dostaw albo bez sprzedaży nie ma wpisu. */
    Map<String, InStockSales.History> history(UUID storeId, Collection<String> itm8s, LocalDate lastSaleDate) {
        if (itm8s.isEmpty() || lastSaleDate == null) {
            return Map.of();
        }
        String[] codes = itm8s.toArray(String[]::new);
        LocalDate from = lastSaleDate.minusDays(HISTORY_DAYS);
        Map<String, NavigableMap<LocalDate, Boolean>> deliveries = new HashMap<>();
        for (DeliveryDay delivery : report.findDeliveryDays(storeId, from.atStartOfDay(),
                PriceCheckService.BASE_SUPPLIER_CODES.toArray(String[]::new), codes)) {
            deliveries.computeIfAbsent(delivery.getItm8(), key -> new TreeMap<>()).put(delivery.getDay(),
                    delivery.getOutsideBase());
        }
        Map<String, NavigableMap<LocalDate, BigDecimal>> daily = new HashMap<>();
        for (DaySale sale : report.findDailySales(storeId, from, lastSaleDate, codes)) {
            daily.computeIfAbsent(sale.getItm8(), key -> new TreeMap<>()).merge(sale.getDay(), sale.getQuantity(),
                    BigDecimal::add);
        }
        Map<String, InStockSales.History> result = new HashMap<>();
        deliveries.forEach((itm8, days) -> {
            NavigableMap<LocalDate, BigDecimal> articleSales = daily.get(itm8);
            if (articleSales != null) {
                result.put(itm8, InStockSales.history(days, articleSales, lastSaleDate));
            }
        });
        return result;
    }
}
