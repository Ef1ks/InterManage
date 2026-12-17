package com.intermanage.backend.sales.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.intermanage.backend.product.dto.ArticleLinkSource;

/**
 * Wiersz porównania sprzedaży: pozycja nomenklatury (rejon, rodzina, podrodzina) albo artykuł. {@code code} to kod
 * nomenklatury bez spacji ("01", "0101", "010101") albo ITM8 artykułu; pusty kod nomenklatury oznacza sprzedaż bez
 * nomenklatury (artykuł spoza kartoteki). {@code name} jest pusta, gdy kodu nie ma w nomenklaturze sklepu albo
 * artykułu w kartotece. EAN i marka tylko przy artykułach. {@code other} to sprzedaż drugiego sklepu w aktualnym
 * okresie, gdy porównujemy z innym sklepem (bez porównania pusta; pozycja, której nasz sklep nie sprzedał, ma u nas
 * zera). {@code leaflets} to gazetki artykułu nachodzące na którykolwiek z okresów (przy nomenklaturze puste).
 * {@code stock}: stan i rotacja z kartoteki i ostatnia dostawa artykułu (przy nomenklaturze i spoza kartoteki puste).
 * {@code link}: artykuł do okna łączenia przy porównaniu ze sklepem (inaczej pusty); gdy jego sklep to nie bieżący,
 * wiersz ma kod tamtego sklepu.
 */
public record SalesComparisonRow(
        String code,
        String name,
        String ean,
        String brand,
        SalesFigures previous,
        SalesFigures current,
        SalesFigures other,
        List<ArticleLeafletMark> leaflets,
        ArticleStock stock,
        ArticleLinkSource link) {

    /**
     * Stan i rotacja tygodniowa z ostatniego raportu kartoteki oraz ostatnie przyjęcie PZ (dzień i dostawca; puste,
     * gdy artykułu nigdy nie przyjęto).
     */
    public record ArticleStock(BigDecimal stock, BigDecimal rotation, LocalDate lastDeliveryDate,
            String lastDeliverySupplierCode, String lastDeliverySupplierName) {
    }

    public SalesComparisonRow(String code, String name, String ean, String brand, SalesFigures previous,
            SalesFigures current, SalesFigures other) {
        this(code, name, ean, brand, previous, current, other, List.of(), null, null);
    }

    public SalesComparisonRow(String code, String name, String ean, String brand, SalesFigures previous,
            SalesFigures current) {
        this(code, name, ean, brand, previous, current, null);
    }

    public SalesComparisonRow withLeaflets(List<ArticleLeafletMark> leaflets) {
        return new SalesComparisonRow(code, name, ean, brand, previous, current, other, leaflets, stock, link);
    }

    public SalesComparisonRow withFigures(SalesFigures previous, SalesFigures current) {
        return new SalesComparisonRow(code, name, ean, brand, previous, current, other, leaflets, stock, link);
    }

    public SalesComparisonRow withStock(ArticleStock stock) {
        return new SalesComparisonRow(code, name, ean, brand, previous, current, other, leaflets, stock, link);
    }

    public SalesComparisonRow withOther(SalesFigures other, ArticleLinkSource link) {
        return new SalesComparisonRow(code, name, ean, brand, previous, current, other, leaflets, stock, link);
    }
}
