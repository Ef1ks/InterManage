package com.intermanage.backend.assistant.component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.assistant.dto.AssistantArticle;
import com.intermanage.backend.assistant.mapper.AssistantMapper;
import com.intermanage.backend.common.component.Margin;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.repository.DocumentLineRepository;
import com.intermanage.backend.mea.repository.MeaDocumentRepository;
import com.intermanage.backend.plucard.dto.ArticlePlu;
import com.intermanage.backend.plucard.service.PluCodeService;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.promotion.repository.PromotionSetupRepository;
import com.intermanage.backend.sales.dto.SalesArticleResponse;
import com.intermanage.backend.sales.service.SalesReportService;

/** Karty artykułów przy odpowiedzi asystenta: dane z kartoteki, dostaw i promocji z chwili odpowiedzi. */
@Component
public class AssistantArticles {

    /** Najwięcej kart artykułów przy jednej odpowiedzi. */
    static final int LIMIT = 5;
    /** Ilu ostatnich dostawców pokazuje karta. */
    static final int SUPPLIERS = 3;
    /** Jak daleko wstecz szukamy ostatniej gazetki. */
    private static final int LEAFLET_YEARS = 2;
    /** Owoce i warzywa: karton z kartoteki nic tam nie mówi. */
    private static final String PRODUCE = "1401";

    /** Dane artykułu spoza kartoteki; {@code caseSize} pusty przy owocach i warzywach. */
    public record Facts(BigDecimal caseSize, List<AssistantArticle.Supplier> suppliers,
            AssistantArticle.LeafletPromotion leafletPromotion, AssistantArticle.TillPromotion tillPromotion,
            ArticlePlu plu) {
    }

    private final SalesReportService salesReports;
    private final DocumentLineRepository documentLines;
    private final MeaDocumentRepository leaflets;
    private final PromotionSetupRepository promotions;
    private final ProductRepository products;
    private final PluCodeService pluCodes;
    private final AssistantMapper mapper;

    public AssistantArticles(SalesReportService salesReports, DocumentLineRepository documentLines,
            MeaDocumentRepository leaflets, PromotionSetupRepository promotions, ProductRepository products,
            PluCodeService pluCodes, AssistantMapper mapper) {
        this.salesReports = salesReports;
        this.documentLines = documentLines;
        this.leaflets = leaflets;
        this.promotions = promotions;
        this.products = products;
        this.pluCodes = pluCodes;
        this.mapper = mapper;
    }

    /** Artykuł do karty; {@code store} pusty = sklep rozmowy. */
    public record Key(UUID storeId, String itm8, AssistantArticle.Store store) {
    }

    /**
     * Artykuły z kartoteki w podanej kolejności (ze stratami okresów, o które pytano), najwyżej {@link #LIMIT};
     * spoza kartoteki są pomijane.
     */
    public List<AssistantArticle> load(Map<Key, List<AssistantArticle.Loss>> articles) {
        List<AssistantArticle> result = new ArrayList<>();
        for (Map.Entry<Key, List<AssistantArticle.Loss>> entry : articles.entrySet()) {
            if (result.size() >= LIMIT) {
                break;
            }
            UUID storeId = entry.getKey().storeId();
            try {
                SalesArticleResponse article = salesReports.article(storeId, entry.getKey().itm8());
                String nomenclature = String.join(" › ", article.nomenclaturePath().stream()
                        .map(option -> option.name()).toList());
                result.add(mapper.toArticle(article, nomenclature.isEmpty() ? null : nomenclature,
                        marginPercent(article), facts(storeId, article), entry.getValue(), entry.getKey().store()));
            } catch (ApiException e) {
                // Artykuł zniknął z kartoteki między wywołaniem narzędzia a odpowiedzią: bez karty.
            }
        }
        return result;
    }

    /** Kod PLU, ostatni dostawcy, ostatnia gazetka i ostatnia promocja z kasy (trwająca albo zakończona, bez przyszłych). */
    Facts facts(UUID storeId, SalesArticleResponse article) {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        boolean produce = article.nomenclaturePath().stream().anyMatch(option -> PRODUCE.equals(option.code()));
        List<AssistantArticle.Supplier> suppliers = documentLines
                .findLastArticleSuppliers(storeId, article.itm8(), SUPPLIERS).stream()
                .map(row -> new AssistantArticle.Supplier(row.getSupplierCode(), row.getSupplierName(),
                        row.getLastDelivery()))
                .toList();
        // Ta sama promocja bywa w MEA i w gazetce sklepu z pliku: przy równym okresie wygrywa MEA (ma numer i tytuł).
        AssistantArticle.LeafletPromotion leaflet = leaflets
                .findArticleLeaflets(storeId, new String[] {article.itm8()}, today.minusYears(LEAFLET_YEARS), today)
                .stream()
                .max(Comparator.comparing(MeaDocumentRepository.ArticleLeaflet::getPromoFrom)
                        .thenComparing(row -> row.getNumber() != null)
                        .thenComparing(MeaDocumentRepository.ArticleLeaflet::getPromoTo))
                .map(row -> new AssistantArticle.LeafletPromotion(row.getNumber(), row.getTitle(), row.getPromoFrom(),
                        row.getPromoTo()))
                .orElse(null);
        AssistantArticle.TillPromotion till = promotions.findLastPromotion(storeId, article.itm8(), today).stream()
                .findFirst()
                .map(row -> new AssistantArticle.TillPromotion(row.getPromoPrice(), row.getRegularPrice(),
                        row.getPromoFrom(), row.getPromoTo()))
                .orElse(null);
        ArticlePlu plu = products.findByStoreIdAndItm8(storeId, article.itm8())
                .map(product -> pluCodes.article(storeId, product)).orElse(null);
        return new Facts(produce ? null : article.caseSize(), suppliers, leaflet, till, plu);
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
