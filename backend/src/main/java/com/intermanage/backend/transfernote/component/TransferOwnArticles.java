package com.intermanage.backend.transfernote.component;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.product.service.ProductCodeLinkService;

/**
 * Własne artykuły sklepu dla towarów z drugiego sklepu MM: w każdym sklepie ten sam towar może mieć inny ITM8. Wołać w
 * transakcji.
 */
@Component
public class TransferOwnArticles {

    /** Artykuł wskazany na pewno albo {@code null} i podobne do wyboru przez osobę. */
    public record Match(Product product, List<Product> candidates) {
    }

    private final TransferArticles articles;
    private final ProductCodeLinkService codes;
    private final ProductRepository products;

    public TransferOwnArticles(TransferArticles articles, ProductCodeLinkService codes, ProductRepository products) {
        this.articles = articles;
        this.codes = codes;
        this.products = products;
    }

    /**
     * Oficjalny EAN wskazuje towar na pewno, kody wagi i sklepu (od 2) są w każdym sklepie inne, więc przy nich muszą się
     * zgadzać też słowa nazwy; tak samo przy krótkich kodach warzyw i owoców (219380).
     * Klucz wyniku: {@link TransferLedger.Item#key()}.
     */
    public Map<String, Match> match(UUID storeId, Collection<TransferLedger.Item> items) {
        Map<String, String> owners = new LinkedHashMap<>();
        for (TransferLedger.Item item : items) {
            if (ProductCodeLinkService.isOfficial(item.ean())) {
                List<ProductCodeLinkService.CodeOwner> found = codes.owners(storeId, item.ean());
                if (found.size() == 1) {
                    owners.put(item.key(), found.getFirst().itm8());
                }
            } else if (isShort(item.ean())) {
                List<ProductCodeLinkService.CodeOwner> found = codes.owners(storeId, item.ean()).stream()
                        .filter(owner -> NameSimilarity.same(item.name(), owner.name())).toList();
                if (found.size() == 1) {
                    owners.put(item.key(), found.getFirst().itm8());
                }
            }
        }
        Map<String, Product> known = new HashMap<>();
        if (!owners.isEmpty()) {
            products.findByStoreIdAndItm8In(storeId, new HashSet<>(owners.values()))
                    .forEach(product -> known.put(product.getItm8(), product));
        }
        Map<String, Match> result = new HashMap<>();
        for (TransferLedger.Item item : items) {
            Product own = known.get(owners.get(item.key()));
            if (own != null && !TransferArticles.key(own.getEan()).isEmpty()) {
                result.put(item.key(), new Match(own, List.of()));
                continue;
            }
            boolean named = item.name() != null && !item.name().isBlank();
            TransferArticles.Match match = articles.matchOther(storeId, item.ean(),
                    named ? List.of(item.name()) : List.of());
            // Sam kod od 2 bez nazwy niczego nie dowodzi.
            boolean certain = match.product() != null && (named || ProductCodeLinkService.isOfficial(item.ean()));
            result.put(item.key(), certain ? new Match(match.product(), List.of())
                    : new Match(null, match.product() != null ? List.of(match.product()) : match.candidates()));
        }
        return result;
    }

    /** Za krótki na EAN: wyszukiwanie po kodzie wzięłoby go za ITM8 albo pominęło. */
    private static boolean isShort(String ean) {
        int length = TransferArticles.key(ean).length();
        return length > 0 && length < TransferArticles.MIN_EAN_LENGTH;
    }
}
