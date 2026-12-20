package com.intermanage.backend.offer.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.offer.dto.OfferItem;
import com.intermanage.backend.offer.entity.OfferProduct;
import com.intermanage.backend.offer.entity.OfferProductPrice;
import com.intermanage.backend.offer.entity.SupplierOffer;
import com.intermanage.backend.offer.repository.OfferProductPriceRepository;
import com.intermanage.backend.offer.repository.OfferProductRepository;
import com.intermanage.backend.offer.repository.SupplierOfferRepository;

/**
 * Katalog towarów hurtowni. Codzienna oferta go odświeża: towar z pliku jest aktywny, brakujący w pliku nieaktywny,
 * nieznany dochodzi. Zapisują się tylko wiersze, w których coś się zmieniło, a zmieniona cena zostawia poprzednią w
 * {@code offer_product_prices}.
 */
@Service
public class OfferCatalogService {

    private static final Logger log = LoggerFactory.getLogger(OfferCatalogService.class);

    /** Od tylu aktywnych towarów plik mniejszy niż 1/{@link #PARTIAL_SHARE} katalogu uznajemy za niepełny. */
    private static final int PARTIAL_FROM = 200;
    private static final int PARTIAL_SHARE = 3;

    private final OfferProductRepository products;
    private final OfferProductPriceRepository prices;
    private final SupplierOfferRepository offers;
    private final ApplicationEventPublisher events;

    public OfferCatalogService(OfferProductRepository products, OfferProductPriceRepository prices,
            SupplierOfferRepository offers, ApplicationEventPublisher events) {
        this.products = products;
        this.prices = prices;
        this.offers = offers;
        this.events = events;
    }

    /** Katalog się zmienił; {@code newEans}: kody towarów, które doszły (zdjęcia do sprawdzenia). */
    public record OfferCatalogChanged(List<String> newEans) {
    }

    /**
     * Wczytuje pozycje jednego maila ({@code offer}: jego pierwszy plik). Oferta starsza niż już wczytana niczego nie
     * zmienia (mail przeczytany z opóźnieniem).
     */
    @Transactional
    public void apply(SupplierOffer offer, List<OfferItem> items) {
        UUID senderId = offer.getSenderId();
        Instant newest = offers.findNewestApplied(senderId).orElse(null);
        if (items.isEmpty() || newest != null && newest.isAfter(offer.getOfferedAt())) {
            return;
        }
        Map<String, OfferItem> byKey = new LinkedHashMap<>();
        for (OfferItem item : items) {
            byKey.merge(item.key(), item, OfferCatalogService::cheaper);
        }
        Map<String, OfferProduct> known = new HashMap<>();
        products.findBySenderId(senderId).forEach(product -> known.put(product.getItemKey(), product));

        Instant at = offer.getOfferedAt();
        List<OfferProduct> added = new ArrayList<>();
        List<OfferProductPrice> formerPrices = new ArrayList<>();
        byKey.forEach((key, item) -> {
            OfferProduct product = known.get(key);
            if (product == null) {
                added.add(new OfferProduct(senderId, offer.getId(), item, at));
            } else if (product.refresh(item, at)) {
                formerPrices.add(new OfferProductPrice(product.getId(), product.getPreviousNetPrice(), at));
            }
        });
        products.saveAll(added);
        prices.saveAll(formerPrices);

        long active = known.values().stream().filter(OfferProduct::isActive).count();
        boolean partial = active >= PARTIAL_FROM && byKey.size() * (long) PARTIAL_SHARE < active;
        int deactivated = 0;
        if (!partial) {
            for (OfferProduct product : known.values()) {
                if (product.isActive() && !byKey.containsKey(product.getItemKey())) {
                    product.deactivate(at);
                    deactivated++;
                }
            }
        }
        offer.applied(added.size(), deactivated, formerPrices.size(), partial);
        offers.save(offer);
        log.info("Oferta {}: {} towarów, nowe {}, wyłączone {}, zmiany ceny {}{}", offer.getSenderName(),
                byKey.size(), added.size(), deactivated, formerPrices.size(), partial ? ", plik niepełny" : "");
        events.publishEvent(new OfferCatalogChanged(added.stream().map(OfferProduct::getEan)
                .filter(Objects::nonNull).toList()));
    }

    /** Ten sam towar dwa razy w pliku: zostaje tańszy. */
    private static OfferItem cheaper(OfferItem first, OfferItem second) {
        if (second.netPrice() == null) {
            return first;
        }
        return first.netPrice() == null || second.netPrice().compareTo(first.netPrice()) < 0 ? second : first;
    }
}
