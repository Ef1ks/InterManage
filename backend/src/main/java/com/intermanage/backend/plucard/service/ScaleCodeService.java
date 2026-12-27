package com.intermanage.backend.plucard.service;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.common.component.ScaleCode;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.service.DataEntryService;
import com.intermanage.backend.newarticle.repository.NewArticleRepository;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.entity.ProductCode;
import com.intermanage.backend.product.entity.ProductCodeLink;
import com.intermanage.backend.product.repository.ProductCodeLinkRepository;
import com.intermanage.backend.product.repository.ProductCodeRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.product.service.ProductCodeLinkMacroService;
import com.intermanage.backend.product.service.ProductCodeLinkService;

/**
 * Kody wagi artykułów: kod 24 sklepu (istniejący, zlecony albo pierwszy wolny) i kody wagi producenta z dostaw
 * ({@link ScaleCode}), które po zatwierdzeniu dostawy dopina w Mercalys makro dopięcia kodów.
 */
@Service
public class ScaleCodeService {

    private static final Logger log = LoggerFactory.getLogger(ScaleCodeService.class);

    private final ProductRepository products;
    private final ProductCodeRepository productCodes;
    private final ProductCodeLinkRepository links;
    private final ProductCodeLinkService codeLinks;
    private final ProductCodeLinkMacroService macros;
    private final DataEntryService dataEntry;
    private final NewArticleRepository newArticles;
    private final TransactionTemplate transaction;

    public ScaleCodeService(ProductRepository products, ProductCodeRepository productCodes,
            ProductCodeLinkRepository links, ProductCodeLinkService codeLinks, ProductCodeLinkMacroService macros,
            DataEntryService dataEntry, NewArticleRepository newArticles, TransactionTemplate transaction) {
        this.products = products;
        this.productCodes = productCodes;
        this.links = links;
        this.codeLinks = codeLinks;
        this.macros = macros;
        this.dataEntry = dataEntry;
        this.newArticles = newArticles;
        this.transaction = transaction;
    }

    /** Kod 24, który artykuł już ma (kod z kartoteki, potem kod priorytetowy, potem inne), albo {@code null}. */
    public String storeCode(UUID storeId, Product product) {
        if (ScaleCode.isStoreCode(product.getEan())) {
            return product.getEan().strip();
        }
        return productCodes.findCurrentByItm8s(storeId, List.of(product.getItm8())).stream()
                .filter(code -> ScaleCode.isStoreCode(code.getEan()))
                .min(Comparator.comparing((ProductCode code) -> !code.isPrio()).thenComparing(ProductCode::getEan))
                .map(code -> code.getEan().strip()).orElse(null);
    }

    /** Najnowsze nieanulowane zlecenie kodu 24 do artykułu (też dopięte, zanim przyjdzie w multikodach). */
    public ProductCodeLink orderedStoreCode(UUID storeId, String itm8) {
        return links.findActiveByItm8(storeId, itm8).stream()
                .filter(link -> !link.isRemoval() && ScaleCode.isStoreCode(link.getEan())).findFirst().orElse(null);
    }

    /**
     * Zlecenie dopięcia pierwszego wolnego kodu 24 (bez kodów zakładanych właśnie nowych artykułów na wagę). Wywoływać
     * w transakcji; blokada sklepu pilnuje, żeby dwa zlecenia nie wzięły tego samego kodu.
     */
    public ProductCodeLink orderFreeStoreCode(UUID storeId, String itm8, UUID userId) {
        products.lockForImport("scale-code:" + storeId);
        Set<String> taken = Set.copyOf(newArticles.findScaleEans(storeId));
        String free = dataEntry.freeScaleCodes(storeId).stream().filter(code -> !taken.contains(code)).findFirst()
                .orElseThrow(() -> ApiException.conflict("Nie ma wolnych kodów 24 (240001-242999)"));
        return codeLinks.createStoreCode(storeId, itm8, free, userId);
    }

    /** Artykuły z kodami tego samego towaru producenta (wspólne pierwsze 6 cyfr wzoru). */
    public List<ProductCodeLinkService.ScaleMatch> family(UUID storeId, String template) {
        return codeLinks.sameScaleFamily(storeId, template);
    }

    /**
     * Po zatwierdzeniu dostawy jedno makro dopięcia: nowe EAN-y artykułów z kartoteki ({@code eans}: EAN → ITM8) i
     * wzory kodów wagi producenta ({@code templates}: wzór → ITM8). Artykuł z wzorem bez kodu 24 dostaje dodatkowo
     * wolny kod 24, żeby dało się go zważyć w sklepie. Kod, którego nie da się zlecić (ma go już artykuł, czeka), jest
     * pomijany: dostawa nie zależy od dopięcia.
     */
    public void linkFromDelivery(UUID storeId, Map<String, String> eans, Map<String, String> templates, UUID userId) {
        boolean[] ordered = {false};
        eans.forEach((ean, itm8) -> ordered[0] |= attempt(ean,
                () -> codeLinks.create(storeId, itm8, ean, false, userId)));
        templates.forEach((template, itm8) -> {
            ordered[0] |= attempt(template, () -> codeLinks.create(storeId, itm8, template, false, userId));
            ordered[0] |= attempt("24 dla " + itm8, () -> {
                Product product = products.findByStoreIdAndItm8(storeId, itm8).orElse(null);
                return product == null || storeCode(storeId, product) != null
                        || orderedStoreCode(storeId, itm8) != null ? null
                                : orderFreeStoreCode(storeId, itm8, userId);
            });
        });
        if (ordered[0]) {
            macros.start(storeId, userId);
        }
    }

    private boolean attempt(String code, java.util.function.Supplier<ProductCodeLink> order) {
        try {
            return transaction.execute(status -> order.get()) != null;
        } catch (ApiException e) {
            log.info("Kod {} z dostawy nie idzie do dopięcia: {}", code, e.getMessage());
            return false;
        }
    }
}
