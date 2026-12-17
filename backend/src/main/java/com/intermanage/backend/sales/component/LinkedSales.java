package com.intermanage.backend.sales.component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.intermanage.backend.product.dto.ArticleLinks;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.sales.repository.SaleRepository;
import com.intermanage.backend.sales.repository.SaleRepository.ArticleSales;

/**
 * Sprzedaż drugiego sklepu do porównania z naszym: artykuł połączony ręcznie z naszym ({@link ArticleLinks}) ma
 * podrodzinę, nazwę, markę i EAN z naszej kartoteki, więc stoi w tej samej pozycji nomenklatury co nasz i przechodzi
 * te same filtry. ITM8 zostaje jego, bo po nim szukamy dostawcy w jego przyjęciach.
 */
@Component
public class LinkedSales {

    private final SaleRepository sales;
    private final ProductRepository products;

    public LinkedSales(SaleRepository sales, ProductRepository products) {
        this.sales = sales;
        this.products = products;
    }

    /** {@code ourItm8}: nasz artykuł połączony z tym, zawsze niepusty. */
    public record LinkedArticle(String getItm8, String ourItm8, String getSubfamilyCode, String getName,
            String getEan, String getBrand, BigDecimal getQuantity, BigDecimal getCostValue,
            BigDecimal getSaleValueGross, BigDecimal getSaleValueNet, BigDecimal getMarginValue)
            implements ArticleSales {
    }

    /** Cała sprzedaż sklepu {@code other} w okresie, połączone artykuły opisane jak w {@code storeId}. */
    public List<ArticleSales> sumArticles(UUID storeId, UUID other, LocalDate from, LocalDate to,
            ArticleLinks links) {
        List<ArticleSales> theirs = sales.sumArticles(other, from, to);
        List<String> ourItm8s = theirs.stream().map(article -> links.counterpart(other, article.getItm8(), storeId))
                .filter(Objects::nonNull).distinct().toList();
        if (ourItm8s.isEmpty()) {
            return theirs;
        }
        Map<String, Product> ours = products.findByStoreIdAndItm8In(storeId, ourItm8s).stream()
                .collect(Collectors.toMap(Product::getItm8, Function.identity(), (first, second) -> first));
        return theirs.stream().map(article -> {
            String itm8 = links.counterpart(other, article.getItm8(), storeId);
            return itm8 == null ? article : described(article, itm8, ours.get(itm8));
        }).toList();
    }

    private static ArticleSales described(ArticleSales article, String ourItm8, Product ours) {
        return new LinkedArticle(article.getItm8(), ourItm8,
                or(ours == null ? null : ours.getSubfamilyCode(), article.getSubfamilyCode()),
                or(ours == null ? null : ours.getName(), article.getName()),
                or(ours == null ? null : ours.getEan(), article.getEan()),
                or(ours == null ? null : ours.getBrand(), article.getBrand()), article.getQuantity(),
                article.getCostValue(), article.getSaleValueGross(), article.getSaleValueNet(),
                article.getMarginValue());
    }

    private static String or(String value, String fallback) {
        return value != null && !value.isBlank() ? value : fallback;
    }
}
