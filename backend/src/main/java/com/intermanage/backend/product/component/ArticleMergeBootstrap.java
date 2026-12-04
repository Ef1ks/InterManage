package com.intermanage.backend.product.component;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.product.repository.ArticleMergeRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Pierwsze wypełnienie wcieleń ITM8 i połączeń artykułów (V165 i V231 tworzą puste tabele, a połączenia sprzed V231
 * nie mają wcielenia): po starcie, w tle, gdy nie ma żadnego wcielenia, każdy sklep we własnej transakcji (ok. 2 s
 * na sklep). Dalej odświeżają je importy kartoteki i multikodów.
 */
@Component
public class ArticleMergeBootstrap {

    private static final Logger log = LoggerFactory.getLogger(ArticleMergeBootstrap.class);

    private final ArticleMergeRepository merges;
    private final StoreRepository stores;
    private final TransactionTemplate transaction;

    public ArticleMergeBootstrap(ArticleMergeRepository merges, StoreRepository stores,
            TransactionTemplate transaction) {
        this.merges = merges;
        this.stores = stores;
        this.transaction = transaction;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void fillOnStart() {
        if (merges.anyEpochs()) {
            return;
        }
        Thread.ofVirtual().name("article-merges-bootstrap").start(() -> {
            for (Store store : stores.findAllOrdered()) {
                try {
                    transaction.executeWithoutResult(status -> merges.refresh(store.getId()));
                } catch (RuntimeException e) {
                    log.warn("Nie udało się połączyć artykułów sklepu {}", store.getNumber(), e);
                }
            }
            log.info("Połączenia artykułów przez multikody: {}", merges.count());
        });
    }
}
