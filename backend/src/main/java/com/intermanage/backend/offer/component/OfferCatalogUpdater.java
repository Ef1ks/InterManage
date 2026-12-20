package com.intermanage.backend.offer.component;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.offer.dto.OfferItem;
import com.intermanage.backend.offer.entity.SupplierOffer;
import com.intermanage.backend.offer.repository.OfferProductRepository;
import com.intermanage.backend.offer.repository.SupplierOfferLineRepository;
import com.intermanage.backend.offer.repository.SupplierOfferRepository;
import com.intermanage.backend.offer.service.OfferCatalogService;
import com.intermanage.backend.offer.service.OfferCatalogService.OfferCatalogChanged;
import com.intermanage.backend.offer.service.OfferNomenclatureService;
import com.intermanage.backend.offer.service.OfferSenderService.OfferSendersChanged;
import com.intermanage.backend.offer.service.OfferStoreDataService;
import com.intermanage.backend.product.service.ProductPhotoStore;

/**
 * Praca w tle po zmianie katalogu ofert: podrodziny z kartotek, dane sklepów do porównania, zdjęcia nowych towarów i
 * na końcu model AI dla towarów, których nikt nie zna. Po starcie buduje katalog z ostatnich ofert zapisanych jeszcze
 * jako pozycje plików (sprzed V304).
 */
@Component
public class OfferCatalogUpdater {

    private static final Logger log = LoggerFactory.getLogger(OfferCatalogUpdater.class);

    private final OfferNomenclatureService nomenclature;
    private final OfferStoreDataService storeData;
    private final ProductPhotoStore photos;
    private final OfferCatalogService catalog;
    private final OfferProductRepository products;
    private final SupplierOfferRepository offers;
    private final SupplierOfferLineRepository lines;
    private final TransactionTemplate transaction;

    public OfferCatalogUpdater(OfferNomenclatureService nomenclature, OfferStoreDataService storeData,
            ProductPhotoStore photos, OfferCatalogService catalog, OfferProductRepository products,
            SupplierOfferRepository offers, SupplierOfferLineRepository lines, TransactionTemplate transaction) {
        this.nomenclature = nomenclature;
        this.storeData = storeData;
        this.photos = photos;
        this.catalog = catalog;
        this.products = products;
        this.offers = offers;
        this.lines = lines;
        this.transaction = transaction;
    }

    @TransactionalEventListener
    public void changed(OfferCatalogChanged event) {
        storeData.catalogChanged();
        background(() -> {
            nomenclature.assignKnown();
            storeData.productsChanged();
            if (!event.newEans().isEmpty()) {
                photos.refreshInBackground(event.newEans());
            }
            storeData.warmUp();
            nomenclature.assignByModel();
            storeData.productsChanged();
        });
    }

    @TransactionalEventListener
    public void sendersChanged(OfferSendersChanged event) {
        storeData.catalogChanged();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void fillOnStart() {
        background(() -> {
            Set<UUID> senders = new HashSet<>(offers.findSenderIds());
            boolean built = false;
            for (UUID sender : senders) {
                if (!products.existsBySenderId(sender)) {
                    transaction.executeWithoutResult(status -> fromLastOffer(sender));
                    built = true;
                }
            }
            if (!built && products.count() > 0) {
                storeData.warmUp();
            }
        });
    }

    private void fromLastOffer(UUID sender) {
        SupplierOffer last = offers.findFirstBySenderIdAndReplacedAtIsNullOrderByOfferedAtDesc(sender).orElse(null);
        if (last != null) {
            List<OfferItem> items = lines.findByOfferIdOrderByPosition(last.getId()).stream().map(OfferItem::of)
                    .toList();
            catalog.apply(last, items);
        }
    }

    private static void background(Runnable task) {
        Thread.ofVirtual().name("offer-catalog").start(() -> {
            try {
                task.run();
            } catch (RuntimeException e) {
                log.warn("Odświeżanie ofert hurtowni w tle przerwane", e);
            }
        });
    }
}
