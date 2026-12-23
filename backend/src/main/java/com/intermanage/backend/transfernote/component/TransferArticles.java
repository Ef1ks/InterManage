package com.intermanage.backend.transfernote.component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.deliorder.entity.OrderCategory;
import com.intermanage.backend.deliorder.entity.OrderCategoryProduct;
import com.intermanage.backend.deliorder.entity.OrderSection;
import com.intermanage.backend.deliorder.repository.OrderSectionRepository;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.entity.ProductCode;
import com.intermanage.backend.product.repository.ProductCodeRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.product.repository.ProductSearch;
import com.intermanage.backend.promotion.dto.PromotionSetupArticle;
import com.intermanage.backend.promotion.service.PromotionSetupService;

/** Artykuły do MM: po kodzie, po nazwie z kartki, z ceną ostatniego zakupu. Wołać w transakcji. */
@Component
public class TransferArticles {

    static final int CANDIDATES = 4;
    private static final double MIN_SCORE = 0.45;
    private static final int SEARCH_LIMIT = 20;
    private static final int MATCH_CANDIDATES = 6;
    private static final int MIN_EAN_LENGTH = 8;
    private static final double SAME_CODE_SCORE = 0.4;
    private static final int MIN_WORD_LENGTH = 4;
    /** Tyle liter ze słowa szukamy w kartotece, w której nazwy są skracane. */
    private static final int STEM_LENGTH = 5;

    /**
     * Artykuł z ceną netto ostatniego zakupu i VAT-em ({@code null} = nieznane). Jednostka jest z multikodów, bo ta
     * z karty artykułu bywa inna niż ta, na którą towar jest naprawdę sprzedawany.
     */
    public record Article(Product product, String unit, BigDecimal unitNet, BigDecimal vatPercent) {
    }

    private final ProductRepository products;
    private final ProductCodeRepository codes;
    private final OrderSectionRepository sections;
    private final PromotionSetupService prices;

    public TransferArticles(ProductRepository products, ProductCodeRepository codes, OrderSectionRepository sections,
            PromotionSetupService prices) {
        this.products = products;
        this.codes = codes;
        this.sections = sections;
        this.prices = prices;
    }

    /** Artykuł po EAN-ie (też z multikodów) albo ITM8; krótki ITM8 ma pierwszeństwo. */
    public Article byCode(UUID storeId, String code) {
        String digits = key(code);
        List<PromotionSetupArticle> found = digits.isEmpty() ? List.of()
                : prices.articles(storeId, List.of(digits)).stream()
                        .filter(article -> article.itm8() != null && !article.draft()).toList();
        PromotionSetupArticle match = found.stream().filter(one -> key(one.itm8()).equals(digits)).findFirst()
                .or(() -> found.stream().findFirst())
                .orElseThrow(() -> ApiException.notFound("W kartotece nie ma artykułu z kodem " + code));
        Product product = products.findByStoreIdAndItm8(storeId, match.itm8())
                .orElseThrow(() -> ApiException.notFound("W kartotece nie ma artykułu z kodem " + code));
        if (product.getEan() == null || product.getEan().isBlank()) {
            throw ApiException.conflict("Artykuł " + product.getName() + " nie ma w kartotece EAN-u");
        }
        return article(product, unit(product, codes.findCurrentByItm8s(storeId, List.of(product.getItm8()))), match);
    }

    /** Ceny znanych artykułów jednym zapytaniem; klucz: ITM8. */
    public Map<String, Article> withPrices(UUID storeId, Collection<Product> known) {
        Map<String, Product> byItm8 = new LinkedHashMap<>();
        known.forEach(product -> byItm8.put(product.getItm8(), product));
        Map<String, PromotionSetupArticle> found = new LinkedHashMap<>();
        if (!byItm8.isEmpty()) {
            prices.articles(storeId, byItm8.values().stream().map(Product::getEan).filter(ean -> !key(ean).isEmpty())
                    .map(TransferArticles::key).distinct().toList()).stream()
                    .filter(article -> article.itm8() != null)
                    .forEach(article -> found.put(article.itm8(), article));
        }
        Map<String, Article> result = new LinkedHashMap<>();
        Map<String, List<ProductCode>> codesByItm8 = byItm8.isEmpty() ? Map.of()
                : codes.findCurrentByItm8s(storeId, byItm8.keySet()).stream()
                        .collect(Collectors.groupingBy(ProductCode::getItm8));
        byItm8.forEach((itm8, product) -> result.put(itm8, article(product,
                unit(product, codesByItm8.getOrDefault(itm8, List.of())), found.get(itm8))));
        return result;
    }

    /** Jednostka kodu, który idzie na MM, potem priorytetowego; z karty tylko bez jednostki w multikodach. */
    private static String unit(Product product, List<ProductCode> found) {
        String ean = key(product.getEan());
        return found.stream().filter(code -> code.getSaleUnit() != null && !code.getSaleUnit().isBlank())
                .filter(code -> code.isPrio() || key(code.getEan()).equals(ean))
                .min(Comparator.comparing(code -> !key(code.getEan()).equals(ean)))
                .map(code -> code.getSaleUnit().strip()).orElse(product.getUnit());
    }

    private static Article article(Product product, String unit, PromotionSetupArticle price) {
        BigDecimal net = price == null ? null : price.lastPurchasePrice();
        return new Article(product, unit, net == null || net.signum() <= 0 ? null : net,
                price == null ? null : price.vatPercent());
    }

    /** Produkty formularza sklepu. */
    public List<Product> form(UUID storeId) {
        Map<UUID, Product> found = new LinkedHashMap<>();
        for (OrderSection section : sections.findByStoreId(storeId)) {
            for (OrderCategory category : section.getCategories()) {
                for (OrderCategoryProduct item : category.getProducts()) {
                    found.putIfAbsent(item.getProduct().getId(), item.getProduct());
                }
            }
        }
        return List.copyOf(found.values());
    }

    /** Artykuł wskazany na pewno albo {@code null} i podobne do wyboru przez osobę. */
    public record Match(Product product, List<Product> candidates) {
    }

    /**
     * Pozycja dokumentu: kod EAN z choć trochę pasującą nazwą albo te same słowa w nazwie dokładnie jednego artykułu.
     * Inaczej podobne artykuły; {@code names} to ta sama pozycja zapisana na kilka sposobów, najlepszy pierwszy.
     */
    public Match match(UUID storeId, String ean, List<String> names) {
        Product coded = null;
        if (key(ean).length() >= MIN_EAN_LENGTH) {
            try {
                coded = byCode(storeId, ean).product();
            } catch (ApiException e) {
                // Kod źle odczytany albo spoza kartoteki: zostaje nazwa.
                coded = null;
            }
        }
        if (coded != null) {
            // Pomylona cyfra potrafi trafić w kod innego towaru.
            String name = coded.getName();
            if (names.isEmpty() || names.stream().anyMatch(read -> NameSimilarity.score(read, name) >= SAME_CODE_SCORE)) {
                return new Match(coded, List.of());
            }
        }
        Map<UUID, Product> similar = new LinkedHashMap<>();
        Map<UUID, Product> same = new LinkedHashMap<>();
        for (String name : names) {
            for (Product product : similar(storeId, name, List.of())) {
                similar.putIfAbsent(product.getId(), product);
                if (NameSimilarity.same(name, product.getName())) {
                    same.putIfAbsent(product.getId(), product);
                }
            }
        }
        if (same.size() == 1) {
            return new Match(same.values().iterator().next(), List.of());
        }
        if (coded != null) {
            similar.putIfAbsent(coded.getId(), coded);
        }
        return new Match(null, similar.values().stream().limit(MATCH_CANDIDATES).toList());
    }

    /** Artykuły podobne do nazwy z kartki, najlepszy pierwszy; {@code form} ma pierwszeństwo przy remisie. */
    public List<Product> similar(UUID storeId, String read, Collection<Product> form) {
        Map<UUID, Product> pool = new LinkedHashMap<>();
        form.forEach(product -> pool.putIfAbsent(product.getId(), product));
        List<String> words = NameSimilarity.words(read).stream().filter(word -> word.length() >= MIN_WORD_LENGTH
                        && Character.isLetter(word.charAt(0)))
                .map(word -> word.substring(0, Math.min(STEM_LENGTH, word.length()))).distinct().toList();
        if (words.size() > 1) {
            search(storeId, words).forEach(product -> pool.putIfAbsent(product.getId(), product));
        }
        words.forEach(word -> search(storeId, List.of(word))
                .forEach(product -> pool.putIfAbsent(product.getId(), product)));
        record Scored(Product product, double score) {
        }
        return new ArrayList<>(pool.values()).stream()
                .filter(product -> !key(product.getEan()).isEmpty())
                .map(product -> new Scored(product, NameSimilarity.score(read, product.getName())))
                .filter(scored -> scored.score() >= MIN_SCORE)
                .sorted(Comparator.comparingDouble(Scored::score).reversed())
                .limit(CANDIDATES).map(Scored::product).toList();
    }

    private List<Product> search(UUID storeId, List<String> words) {
        return products.findBy(ProductSearch.inStoreMatching(storeId, words),
                query -> query.sortBy(ProductSearch.ORDER).limit(SEARCH_LIMIT).all());
    }

    /** Kod bez zer wiodących i znaków. */
    public static String key(String code) {
        return code == null ? "" : code.replaceAll("\\D", "").replaceFirst("^0+", "");
    }
}
