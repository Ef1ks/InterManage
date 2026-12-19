package com.intermanage.backend.newarticle.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.deliprice.entity.PriceCalculation;
import com.intermanage.backend.deliprice.repository.PriceCalculationRepository;
import com.intermanage.backend.deliprice.service.PriceCalculationService;
import com.intermanage.backend.newarticle.entity.NewArticle;
import com.intermanage.backend.newarticle.repository.NewArticleRepository;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.product.service.ProductImportService;

/**
 * Nowy wyrób z kalkulatora cen: która kalkulacja może założyć kartotekę i połączenie jej z artykułem, gdy przyjdzie
 * w raporcie kartoteki (wcześniej artykuł nie ma ITM8).
 */
@Service
public class NewArticleCalculationService {

    private static final Logger log = LoggerFactory.getLogger(NewArticleCalculationService.class);

    private final NewArticleRepository articles;
    private final PriceCalculationRepository calculations;
    private final ProductRepository products;
    private final LiveEvents live;
    private final TransactionTemplate transaction;

    public NewArticleCalculationService(NewArticleRepository articles, PriceCalculationRepository calculations,
            ProductRepository products, LiveEvents live, TransactionTemplate transaction) {
        this.articles = articles;
        this.calculations = calculations;
        this.products = products;
        this.live = live;
        this.transaction = transaction;
    }

    /** Kalkulacja nowego wyrobu, który jeszcze nie ma kartoteki ani zlecenia; przeszkoda to 404 albo 409 z powodem. */
    @Transactional(readOnly = true)
    public PriceCalculation requireNew(UUID storeId, UUID calculationId) {
        PriceCalculation calculation = calculations.findInStore(storeId, calculationId)
                .filter(found -> found.getDeletedAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono kalkulacji"));
        if (calculation.getProduct() != null || calculation.getRecipeId() != null) {
            throw ApiException.conflict("Ta kalkulacja ma już artykuł w kartotece");
        }
        requireNoOrder(storeId, calculationId);
        return calculation;
    }

    void requireNoOrder(UUID storeId, UUID calculationId) {
        articles.findForCalculation(storeId, calculationId).stream().findFirst().ifPresent(order -> {
            throw ApiException.conflict("Artykuł tego wyrobu jest już zakładany: " + order.getName() + ", kod "
                    + order.getEan());
        });
    }

    /** Działy wyrobów kalkulatora: z innego kalkulacja nie mogłaby potem wziąć artykułu. */
    static boolean isFinished(String nomenclature) {
        return nomenclature != null
                && PriceCalculationService.FINISHED_NOMENCLATURES.stream().anyMatch(nomenclature::startsWith);
    }

    /** Nowy raport kartoteki: kalkulacje dostają założone artykuły. Błąd nie może zepsuć zakończonego importu. */
    @EventListener
    public void afterCatalogImport(ProductImportService.CatalogImported event) {
        try {
            transaction.executeWithoutResult(status -> link(event.storeId()));
        } catch (RuntimeException e) {
            log.warn("Łączenie kalkulacji z nowymi artykułami sklepu {}", event.storeId(), e);
        }
    }

    private void link(UUID storeId) {
        List<NewArticle> waiting = articles.findWaitingForCatalog(storeId);
        if (waiting.isEmpty()) {
            return;
        }
        Map<String, Product> byEan = products.findByStoreIdAndEanIn(storeId,
                        waiting.stream().map(NewArticle::getEan).toList()).stream()
                .collect(Collectors.toMap(Product::getEan, Function.identity(), (first, second) -> first));
        boolean changed = false;
        for (NewArticle order : waiting) {
            Product product = byEan.get(order.getEan());
            if (product == null) {
                continue;
            }
            calculations.findInStore(storeId, order.getCalculationId())
                    .filter(calculation -> calculation.getDeletedAt() == null && calculation.getProduct() == null)
                    .filter(calculation -> isFinished(product.getNomenclature())
                            && !calculations.existsActiveForProduct(storeId, product.getId()))
                    .ifPresent(calculation -> calculation.linkProduct(product));
            order.calculationLinked();
            changed = true;
        }
        if (changed) {
            live.publish(storeId, "new-articles", Map.of());
        }
    }
}
