package com.intermanage.backend.sales.service;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.sales.dto.ReportExcludedArticleItem;
import com.intermanage.backend.sales.entity.ArticleExclusionReason;
import com.intermanage.backend.sales.entity.ArticleExclusionReport;
import com.intermanage.backend.sales.entity.ReportExcludedArticle;
import com.intermanage.backend.sales.mapper.ReportExcludedArticleMapper;
import com.intermanage.backend.sales.repository.ReportExcludedArticleRepository;

/**
 * Artykuły zdjęte z raportów stanów na stałe, wspólne dla sklepu: w Ujemnych stanach „zrobione” albo
 * „nie poprawiamy”, w Raporcie zerówek „zablokowane”. Raport ich nie pokazuje, dopóki ktoś ich nie przywróci.
 */
@Service
public class ReportArticleExclusionService {

    private final ReportExcludedArticleRepository excluded;
    private final ProductRepository products;
    private final AppUserRepository users;
    private final ReportExcludedArticleMapper mapper;

    public ReportArticleExclusionService(ReportExcludedArticleRepository excluded, ProductRepository products,
            AppUserRepository users, ReportExcludedArticleMapper mapper) {
        this.excluded = excluded;
        this.products = products;
        this.users = users;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<ReportExcludedArticleItem> list(UUID storeId, ArticleExclusionReport report) {
        return excluded.findActive(storeId, report).stream().map(mapper::toItem).toList();
    }

    /** ITM8 artykułów, których raport nie pokazuje. */
    @Transactional(readOnly = true)
    public Set<String> excludedItm8s(UUID storeId, ArticleExclusionReport report) {
        return excluded.findActiveItm8s(storeId, report);
    }

    /**
     * Zdejmuje artykuły z raportu z powodem. Artykuł już zdjęty dostaje nowy powód, więc drugie kliknięcie
     * niczego nie psuje.
     */
    @Transactional
    public List<ReportExcludedArticleItem> exclude(UUID storeId, ArticleExclusionReport report,
            Collection<String> itm8s, ArticleExclusionReason reason, UUID userId) {
        if (!reason.appliesTo(report)) {
            throw ApiException.badRequest("Ten powód nie pasuje do raportu");
        }
        Set<String> wanted = itm8s.stream().map(String::strip).filter(itm8 -> !itm8.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<String, Product> found = products.findByStoreIdAndItm8In(storeId, wanted).stream()
                .collect(Collectors.toMap(Product::getItm8, Function.identity(), (first, second) -> first));
        if (found.isEmpty()) {
            throw ApiException.notFound("Nie znaleziono artykułów w kartotece sklepu");
        }
        AppUser user = users.findById(userId).orElseThrow();
        Map<UUID, ReportExcludedArticle> present = excluded
                .findActiveByProducts(found.values().stream().map(Product::getId).toList(), report).stream()
                .collect(Collectors.toMap(article -> article.getProduct().getId(), Function.identity()));
        List<ReportExcludedArticle> result = wanted.stream().map(found::get).filter(product -> product != null)
                .map(product -> {
                    ReportExcludedArticle article = present.get(product.getId());
                    if (article != null) {
                        if (article.getReason() != reason) {
                            article.changeReason(reason, user);
                        }
                        return article;
                    }
                    return excluded.save(new ReportExcludedArticle(product, report, reason, user));
                }).toList();
        excluded.flush();
        return result.stream().map(mapper::toItem).toList();
    }

    /** Artykuł wraca do raportu. */
    @Transactional
    public void remove(UUID storeId, ArticleExclusionReport report, UUID id, UUID userId) {
        excluded.findActiveInStore(storeId, report, id)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono artykułu na liście zdjętych z raportu"))
                .remove(users.getReferenceById(userId));
    }
}
