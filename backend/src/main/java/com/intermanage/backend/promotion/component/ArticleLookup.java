package com.intermanage.backend.promotion.component;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.product.component.PendingProduct;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductDraftRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.promotion.dto.PromotionSetupArticle;
import com.intermanage.backend.promotion.service.PromotionSetupService;

/**
 * Artykuł po ITM8 albo dowolnym jego EAN-ie, do zleceń na jednym artykule (promocje, naprawa karty, stany, protokoły,
 * usunięcie). Artykuł potwierdzony po ostatnim raporcie kartoteki też tu jest: w polu {@code itm8} ma na razie EAN
 * ({@link PendingProduct}).
 */
@Component
public class ArticleLookup {

    /** Artykuł z cenami; {@code product} czekający na raport nie jest w bazie ({@link Product#isPending}). */
    public record Found(Product product, PromotionSetupArticle prices) {
    }

    private final PromotionSetupService articles;
    private final ProductRepository products;
    private final ProductDraftRepository drafts;

    public ArticleLookup(PromotionSetupService articles, ProductRepository products, ProductDraftRepository drafts) {
        this.articles = articles;
        this.products = products;
        this.drafts = drafts;
    }

    /** Ceny artykułów dla kodów; artykuł bez ITM8 ma w tym polu EAN. */
    public List<PromotionSetupArticle> prices(UUID storeId, Collection<String> codes) {
        return articles.articles(storeId, codes).stream().filter(article -> article.itm8() != null || article.draft())
                .map(ArticleLookup::withCode).toList();
    }

    /** Krótki ITM8 bywa też czyimś EAN-em: wygrywa artykuł z tym ITM8. Bez EAN-u makro nie otworzy karty. */
    public PromotionSetupArticle price(UUID storeId, String code) {
        String digits = key(code);
        List<PromotionSetupArticle> found = digits.isEmpty() ? List.of() : prices(storeId, List.of(digits));
        PromotionSetupArticle article = found.stream()
                .filter(one -> !one.draft() && key(one.itm8()).equals(digits)).findFirst()
                .or(() -> found.stream().findFirst()).orElseThrow(() -> notFound(code));
        if (article.ean() == null || article.ean().isBlank()) {
            throw ApiException.conflict("Artykuł " + article.name() + " nie ma w kartotece EAN-u");
        }
        return article;
    }

    public Found find(UUID storeId, String code) {
        PromotionSetupArticle article = price(storeId, code);
        Product product = article.draft()
                ? drafts.findPendingByEans(storeId, List.of(key(article.ean()))).stream().findFirst()
                        .map(PendingProduct::of).orElseThrow(() -> notFound(code))
                : products.findByStoreIdAndItm8(storeId, article.itm8()).orElseThrow(() -> notFound(code));
        if (product.getEan() == null || product.getEan().isBlank()) {
            throw ApiException.conflict("Artykuł " + product.getName() + " nie ma w kartotece EAN-u");
        }
        return new Found(product, article);
    }

    private static PromotionSetupArticle withCode(PromotionSetupArticle article) {
        if (article.itm8() != null) {
            return article;
        }
        String ean = PendingProduct.thirteen(article.ean());
        return new PromotionSetupArticle(article.code(), ean, ean, article.name(), article.brand(),
                article.vatPercent(), article.regularPrice(), article.lastPurchasePrice(), article.lastPurchaseDate(),
                article.subfamilyCode(), true);
    }

    private static ApiException notFound(String code) {
        return ApiException.notFound("W kartotece nie ma artykułu z kodem " + code);
    }

    private static String key(String code) {
        return code == null ? "" : code.replaceAll("\\D", "").replaceFirst("^0+", "");
    }
}
