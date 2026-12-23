package com.intermanage.backend.transfernote.component;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StorePartnerRepository;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Sklepy, dla których można wystawić MM bez zamówienia: aktywne z tym samym NIP-em (jedna firma, znajomość niepotrzebna).
 * Gdy któryś ze sklepów nie ma wpisanego NIP-u, decyduje znajomość. Sklep z innym NIP-em to inna firma, więc towar
 * idzie do niego fakturą, a nie MM.
 */
@Component
public class TransferStores {

    /** Od tylu podobieństwa nazwa z rozmowy wskazuje sklep („Zieloną Górę” i „Zielona Góra”). */
    private static final double MIN_SCORE = 0.6;
    /** Sklepy prawie tak samo podobne: wybiera osoba. */
    private static final double SAME_SCORE = 0.1;

    private final StoreRepository stores;
    private final StorePartnerRepository partners;

    public TransferStores(StoreRepository stores, StorePartnerRepository partners) {
        this.stores = stores;
        this.partners = partners;
    }

    public List<Store> allowed(UUID storeId) {
        Store from = stores.findById(storeId).orElse(null);
        return from == null ? List.of() : stores.findActiveOrdered().stream()
                .filter(store -> allowed(from, store)).toList();
    }

    private boolean allowed(Store from, Store to) {
        if (from.getId().equals(to.getId())) {
            return false;
        }
        return from.getNip() != null && to.getNip() != null ? from.getNip().equals(to.getNip())
                : partners.arePartners(from.getId(), to.getId());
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
