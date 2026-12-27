package com.intermanage.backend.store.component;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * MM wolno wystawić tylko między sklepami jednej firmy (ten sam NIP). Towar do sklepu z innym NIP-em to sprzedaż,
 * czyli faktura.
 */
@Component
public class SameCompany {

    private final StoreRepository stores;

    public SameCompany(StoreRepository stores) {
        this.stores = stores;
    }

    /** Dlaczego między tymi sklepami nie może być MM; {@code null}, gdy może. */
    public String problem(UUID first, UUID second) {
        if (stores.isSameCompany(first, second)) {
            return null;
        }
        for (UUID id : new UUID[] {first, second}) {
            Store store = stores.findById(id).orElse(null);
            if (store != null && (store.getNip() == null || store.getNip().isBlank())) {
                return "Sklep " + store.getNumber() + " nie ma wpisanego NIP-u. Uzupełnij go w Ustawieniach (Sklepy), "
                        + "bo MM można wystawić tylko między sklepami z tym samym NIP-em";
            }
        }
        return "Inny NIP: potrzebna faktura, nie MM";
    }

    public void require(UUID first, UUID second) {
        String problem = problem(first, second);
        if (problem != null) {
            throw ApiException.badRequest(problem);
        }
    }
}
