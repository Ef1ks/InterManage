package com.intermanage.backend.sales.component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import com.intermanage.backend.product.dto.ArticleLinkSource;
import com.intermanage.backend.product.dto.ArticleLinks;
import com.intermanage.backend.sales.repository.SaleRepository.ArticleSales;

/**
 * Sprzedaż kilku sklepów złączona w jedną listę artykułów. Ten sam krajowy ITM8 to jeden artykuł, tak samo artykuły
 * połączone ręcznie ({@link ArticleLinks}). Lokalny ITM8 ({@code 99…}) bez połączenia to w każdym sklepie inny towar,
 * więc zostaje osobno i dostaje id swojego sklepu. Nazwa, marka, EAN i podrodzina są z pierwszego sklepu, który je ma,
 * dlatego artykuł cały stoi w jednej podrodzinie.
 */
public final class JoinedSales {

    private static final String LOCAL_PREFIX = "99";

    private final List<UUID> stores;
    private final ArticleLinks links;

    /** {@code stores}: bieżący sklep pierwszy; w tej kolejności idą też listy sprzedaży w {@link #join}. */
    public JoinedSales(List<UUID> stores, ArticleLinks links) {
        this.stores = stores;
        this.links = links;
    }

    /** {@code owner}: sklep, którego jest lokalny ITM8; krajowy ma {@code null}. */
    private record Key(String itm8, UUID owner) {
    }

    private record Sold(UUID store, ArticleSales article) {
    }

    /**
     * Artykuł z sumą sklepów. {@code foreignStore}: sklep lokalnego ITM8, gdy to nie bieżący, inaczej {@code null}.
     * {@code link}: artykuł pierwszego sklepu, który go sprzedał, do okna łączenia.
     */
    public record JoinedArticle(String getItm8, UUID foreignStore, String getSubfamilyCode, String getName,
            String getEan, String getBrand, BigDecimal getQuantity, BigDecimal getCostValue,
            BigDecimal getSaleValueGross, BigDecimal getSaleValueNet, BigDecimal getMarginValue,
            ArticleLinkSource link)
            implements ArticleSales {
    }

    /** Klucz artykułu sklepu o numerze {@code store} na liście, wspólny dla złączonych artykułów. */
    public Object key(int store, String itm8) {
        return keyOf(stores.get(store), itm8);
    }

    /** Klucz złączonego artykułu, równy kluczom jego składników. */
    public Object key(JoinedArticle article) {
        return new Key(article.getItm8(), !isLocal(article.getItm8()) ? null
                : article.foreignStore() != null ? article.foreignStore() : stores.getFirst());
    }

    /**
     * Suma {@code summed} po artykułach, a opis artykułu (nazwa, podrodzina) z {@code all}: pełnej sprzedaży sklepów,
     * żeby po filtrze dostawcy artykuł nie zmienił podrodziny.
     */
    public List<JoinedArticle> join(List<List<ArticleSales>> all, List<List<ArticleSales>> summed) {
        Map<Key, List<Sold>> details = grouped(all);
        List<JoinedArticle> result = new ArrayList<>();
        grouped(summed).forEach((key, sold) -> {
            List<ArticleSales> sales = sold.stream().map(Sold::article).toList();
            List<ArticleSales> described = details.get(key).stream().map(Sold::article).toList();
            result.add(new JoinedArticle(key.itm8(),
                    key.owner() == null || key.owner().equals(stores.getFirst()) ? null : key.owner(),
                    first(described, ArticleSales::getSubfamilyCode), first(described, ArticleSales::getName),
                    first(described, ArticleSales::getEan), first(described, ArticleSales::getBrand),
                    sum(sales, ArticleSales::getQuantity), sum(sales, ArticleSales::getCostValue),
                    sum(sales, ArticleSales::getSaleValueGross), sum(sales, ArticleSales::getSaleValueNet),
                    sum(sales, ArticleSales::getMarginValue), link(details.get(key))));
        });
        return result;
    }

    private ArticleLinkSource link(List<Sold> sold) {
        Sold first = sold.getFirst();
        return new ArticleLinkSource(first.store(), first.article().getItm8(),
                sold.stream().anyMatch(item -> links.linkId(item.store(), item.article().getItm8()) != null),
                sold.stream().map(Sold::store).distinct().count() < stores.size());
    }

    private Map<Key, List<Sold>> grouped(List<List<ArticleSales>> perStore) {
        Map<Key, List<Sold>> result = new LinkedHashMap<>();
        for (int store = 0; store < perStore.size(); store++) {
            for (ArticleSales article : perStore.get(store)) {
                result.computeIfAbsent(keyOf(stores.get(store), article.getItm8()), key -> new ArrayList<>(1))
                        .add(new Sold(stores.get(store), article));
            }
        }
        return result;
    }

    private Key keyOf(UUID store, String itm8) {
        String linked = links.key(store, itm8);
        if (!isLocal(linked)) {
            return new Key(linked, null);
        }
        // Lokalny kod należy do sklepu, od którego grupa ma klucz: w innym sklepie ten sam kod to inny towar.
        UUID owner = links.keyStore(store, itm8);
        return new Key(linked, owner == null ? store : owner);
    }

    /** Kod nadany w sklepie ({@code 99…}): w każdym sklepie to inny towar. */
    public static boolean isLocal(String itm8) {
        return itm8.replaceFirst("^0+", "").startsWith(LOCAL_PREFIX);
    }

    private static String first(List<ArticleSales> articles, Function<ArticleSales, String> value) {
        return articles.stream().map(value).filter(text -> text != null && !text.isBlank()).findFirst().orElse(null);
    }

    private static BigDecimal sum(List<ArticleSales> articles, Function<ArticleSales, BigDecimal> value) {
        return articles.stream().map(value).filter(amount -> amount != null).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
