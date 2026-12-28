package com.intermanage.backend.transfernote.component;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Sklepy, dla których można wystawić MM: aktywne z tym samym NIP-em (jedna firma, znajomość niepotrzebna). Sklep z
 * innym NIP-em albo bez NIP-u odpada, bo towar do innej firmy idzie fakturą, a nie MM.
 */
@Component
public class TransferStores {

    /** Od tylu podobieństwa nazwa z rozmowy wskazuje sklep („Zieloną Górę” i „Zielona Góra”). */
    private static final double MIN_SCORE = 0.6;
    /** Sklepy prawie tak samo podobne: wybiera osoba. */
    private static final double SAME_SCORE = 0.1;

    private final StoreRepository stores;

    public TransferStores(StoreRepository stores) {
        this.stores = stores;
    }

    public List<Store> allowed(UUID storeId) {
        Store from = stores.findById(storeId).orElse(null);
        return from == null ? List.of() : stores.findActiveOrdered().stream()
                .filter(store -> allowed(from, store)).toList();
    }

    private boolean allowed(Store from, Store to) {
        return !from.getId().equals(to.getId()) && from.getNip() != null && from.getNip().equals(to.getNip());
    }

    /** Sklepy pasujące do numeru albo nazwy od osoby; więcej niż jeden = trzeba dopytać. */
    public List<Store> matching(UUID storeId, String text) {
        List<Store> allowed = allowed(storeId);
        for (String digits : text.split("\\D+")) {
            if (digits.length() >= 3) {
                return allowed.stream().filter(store -> store.hasNumber(digits)).toList();
            }
        }
        double best = allowed.stream().mapToDouble(store -> NameSimilarity.score(text, store.getName())).max()
                .orElse(0);
        return best < MIN_SCORE ? List.of() : allowed.stream()
                .filter(store -> NameSimilarity.score(text, store.getName()) > best - SAME_SCORE).toList();
    }
}
