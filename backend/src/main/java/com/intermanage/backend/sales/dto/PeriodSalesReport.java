package com.intermanage.backend.sales.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.product.dto.ArticleLinkSource;

/**
 * Sprzedaż za okres po nomenklaturze, tylko z artykułów spełniających filtry. {@code regions}: drzewo rejon → rodzina
 * → podrodzina w kolejności kodów, na końcu „Bez nomenklatury” (kod pusty). Artykuły podrodziny są osobnym
 * zapytaniem. {@code brands}: marki do wyboru w filtrze (po filtrze nomenklatury). Z porównaniem ze sklepem
 * ({@code compareStore}) {@code otherTotal}, {@code otherArticleCount} i {@code other} każdej pozycji to sprzedaż
 * drugiego sklepu z tymi samymi filtrami; bez porównania są {@code null}. Przy złączeniu sklepów
 * ({@code joinStores}) wszystkie liczby to suma sklepów, a {@code stores} ma udział każdego z nich (bieżący pierwszy);
 * bez złączenia lista jest pusta.
 */
public record PeriodSalesReport(LocalDate from, LocalDate to, Figures total, int articleCount, List<Brand> brands,
        List<Node> regions, Figures otherTotal, Integer otherArticleCount, List<StoreSales> stores) {

    /** Marża % od sprzedaży brutto. */
    public record Figures(BigDecimal quantity, BigDecimal costValue, BigDecimal saleValueGross,
            BigDecimal saleValueNet, BigDecimal marginValue, BigDecimal marginPercent) {
    }

    /** {@code level}: REGION, FAMILY albo SUBFAMILY. Podrodzina nie ma {@code children}. */
    public record Node(String code, String name, String level, Figures figures, int articleCount, Figures other,
            List<Node> children) {
    }

    /**
     * {@code localStore}: numer innego sklepu, gdy to jego lokalny ITM8 (u nas ten kod to inny towar). {@code link}:
     * do okna łączenia, w raporcie jednego sklepu {@code null}.
     */
    public record Article(String itm8, String ean, String name, String brand, Figures figures, Figures other,
            String localStore, ArticleLinkSource link) {
    }

    /** Sklep w złączonej sprzedaży; {@code lastSaleDate}: do kiedy ma wgraną sprzedaż. */
    public record StoreSales(UUID id, String number, String name, LocalDate lastSaleDate, int articleCount,
            Figures figures) {
    }

    public record Brand(String name, int articleCount) {
    }
}
