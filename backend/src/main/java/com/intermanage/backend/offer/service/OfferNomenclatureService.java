package com.intermanage.backend.offer.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.nomenclature.entity.Nomenclature;
import com.intermanage.backend.nomenclature.entity.NomenclatureLevel;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.offer.component.OfferCategoryModel;
import com.intermanage.backend.offer.entity.OfferProduct;
import com.intermanage.backend.offer.repository.OfferProductRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Podrodzina towarów hurtowni: najpierw najczęstsza z kartotek sklepów, potem z tego samego EAN-u u innej hurtowni, a
 * dopiero towar, którego nikt nie zna, ocenia model AI. Wynik zostaje przy towarze, więc model ocenia go raz.
 */
@Service
public class OfferNomenclatureService {

    private static final Logger log = LoggerFactory.getLogger(OfferNomenclatureService.class);

    /** Nazwy w jednym zapytaniu; drzewo nomenklatury (ok. 37 tys. tokenów) idzie w każdym, więc paczka jest duża. */
    private static final int BATCH = 50;

    /** Najwięcej towarów ocenianych przez model po jednej ofercie. */
    private static final int RUN_LIMIT = 4000;

    /** Po tylu dniach model ocenia jeszcze raz towar, którego poprzednio nie rozpoznał. */
    private static final int RETRY_DAYS = 30;

    private final OfferProductRepository products;
    private final NomenclatureRepository nomenclatures;
    private final StoreRepository stores;
    private final OfferCategoryModel model;
    private final ReentrantLock running = new ReentrantLock();

    public OfferNomenclatureService(OfferProductRepository products, NomenclatureRepository nomenclatures,
            StoreRepository stores, OfferCategoryModel model) {
        this.products = products;
        this.nomenclatures = nomenclatures;
        this.stores = stores;
        this.model = model;
    }

    /** Podrodziny z kartotek: jedno zapytanie, bez modelu. */
    public void assignKnown() {
        int catalog = products.assignFromCatalogs();
        int copied = products.copyBetweenSenders();
        log.info("Podrodziny ofert: {} z kartotek, {} z innej hurtowni", catalog, copied);
    }

    /** Towary spoza kartotek ocenia model, paczkami; przerwane dokończy następna oferta. */
    public void assignByModel() {
        if (!model.available() || !running.tryLock()) {
            return;
        }
        try {
            Instant now = Instant.now();
            List<OfferProduct> unknown = products.findWithoutSubfamily(now.minus(Duration.ofDays(RETRY_DAYS)),
                    Limit.of(RUN_LIMIT));
            Map<String, String> tree = unknown.isEmpty() ? Map.of() : tree();
            if (tree.isEmpty()) {
                return;
            }
            int assigned = 0;
            for (int from = 0; from < unknown.size(); from += BATCH) {
                List<OfferProduct> batch = unknown.subList(from, Math.min(from + BATCH, unknown.size()));
                Map<Integer, String> answer = model.categorize(tree, batch.stream().map(OfferProduct::getName).toList());
                List<Long> unrecognized = new ArrayList<>();
                for (int i = 0; i < batch.size(); i++) {
                    String code = answer.get(i);
                    if (code != null && code.length() == 6 && tree.containsKey(code)) {
                        assigned += products.assignByAi(batch.get(i).getId(), code, now);
                    } else if (code != null) {
                        unrecognized.add(batch.get(i).getId());
                    }
                }
                if (!unrecognized.isEmpty()) {
                    products.markAiChecked(unrecognized, now);
                }
            }
            log.info("Podrodziny ofert: model dopasował {} z {} nowych towarów", assigned, unknown.size());
        } catch (GeminiJsonClient.Unavailable e) {
            log.warn("Podrodziny ofert: model nie odpowiada ({}), reszta po następnej ofercie", e.getMessage());
        } finally {
            running.unlock();
        }
    }

    /** Drzewo sklepu, który ma najwięcej podrodzin: nomenklatura jest krajowa, a sklepy różnią się datą raportu. */
    private Map<String, String> tree() {
        Store best = null;
        long most = 0;
        for (Store store : stores.findActiveOrdered()) {
            long count = nomenclatures.countByStoreIdAndLevel(store.getId(), NomenclatureLevel.SUBFAMILY);
            if (count > most) {
                most = count;
                best = store;
            }
        }
        Map<String, String> tree = new LinkedHashMap<>();
        if (best != null) {
            for (Nomenclature item : nomenclatures.findAllByStore(best.getId())) {
                tree.put(item.getCode(), item.getName());
            }
        }
        return tree;
    }
}
