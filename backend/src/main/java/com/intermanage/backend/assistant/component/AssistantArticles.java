package com.intermanage.backend.assistant.component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.assistant.dto.AssistantArticle;
import com.intermanage.backend.assistant.mapper.AssistantMapper;
import com.intermanage.backend.common.component.Margin;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.sales.dto.SalesArticleResponse;
import com.intermanage.backend.sales.service.SalesReportService;

/** Karty artykułów przy odpowiedzi asystenta: dane z kartoteki z chwili odpowiedzi. */
@Component
public class AssistantArticles {

    /** Najwięcej kart artykułów przy jednej odpowiedzi. */
    static final int LIMIT = 5;

    private final SalesReportService salesReports;
    private final AssistantMapper mapper;

    public AssistantArticles(SalesReportService salesReports, AssistantMapper mapper) {
        this.salesReports = salesReports;
        this.mapper = mapper;
    }

    /** Artykuły z kartoteki w podanej kolejności, najwyżej {@link #LIMIT}; spoza kartoteki są pomijane. */
    public List<AssistantArticle> load(UUID storeId, Collection<String> itm8s) {
        List<AssistantArticle> result = new ArrayList<>();
        for (String itm8 : itm8s) {
            if (result.size() >= LIMIT) {
                break;
            }
            try {
                SalesArticleResponse article = salesReports.article(storeId, itm8);
                String nomenclature = String.join(" › ", article.nomenclaturePath().stream()
                        .map(option -> option.name()).toList());
                result.add(mapper.toArticle(article, nomenclature.isEmpty() ? null : nomenclature,
                        marginPercent(article)));
            } catch (ApiException e) {
                // Artykuł zniknął z kartoteki między wywołaniem narzędzia a odpowiedzią: bez karty.
            }
        }
        return result;
    }

    /** Marża z ceny regularnej i zakupu z kartoteki, od sprzedaży brutto; bez którejś z danych pusta. */
    static BigDecimal marginPercent(SalesArticleResponse article) {
        if (article.salePrice() == null || article.salePrice().signum() <= 0 || article.vatPercent() == null
                || article.purchasePrice() == null) {
            return null;
        }
        return Margin.percent(article.salePrice(), article.vatPercent(), article.purchasePrice(), 2);
    }
}
