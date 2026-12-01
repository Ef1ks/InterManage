package com.intermanage.backend.document.component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;

import jakarta.persistence.criteria.AbstractQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;

/**
 * Czy faktura KSeF należy do przyjęcia PZ po numerze (numer faktury = nr dokumentu dostawcy). Numer nie jest
 * unikalny między dostawcami (FS 69/11/2026 od Bertholda i od JUROP), więc faktura pasuje, chyba że dostawca
 * przyjęcia ma na liście dostawców sklepu prawdziwy NIP inny niż NIP sprzedawcy. Dostawca bez NIP-u albo z NIP-em
 * zastępczym (zera z przodu, np. baza 0000005380) nie wyklucza faktury.
 */
@Component
public class DeliveryInvoiceMatch {

    private final SupplierRepository suppliers;

    public DeliveryInvoiceMatch(SupplierRepository suppliers) {
        this.suppliers = suppliers;
    }

    /** Sprawdzanie w pamięci dla dokumentów z podanych sklepów. */
    public Checker forStores(Collection<UUID> storeIds) {
        Map<String, String> nips = new HashMap<>();
        if (!storeIds.isEmpty()) {
            for (Supplier supplier : suppliers.findWithRealNip(storeIds)) {
                nips.putIfAbsent(key(supplier.getStore().getId(), supplier.getCode()), supplier.getNip());
            }
        }
        return (document, sellerNip) -> {
            if (document.getSupplierCode() == null) {
                return true;
            }
            String nip = nips.get(key(document.getStore().getId(), document.getSupplierCode()));
            return nip == null || !realNip(nip) || nip.equals(sellerNip);
        };
    }

    @FunctionalInterface
    public interface Checker {
        boolean matches(Document document, String sellerNip);
    }

    /** NIP z listy dostawców, który coś mówi: 10 cyfr, nie od zera. */
    public static boolean realNip(String nip) {
        return nip != null && nip.matches("[1-9]\\d{9}");
    }

    /** To samo w zapytaniu: nie ma dostawcy przyjęcia z prawdziwym NIP-em innym niż {@code sellerNip}. */
    public static Predicate sameSupplier(AbstractQuery<?> parent, CriteriaBuilder cb, Path<Document> document,
            Expression<String> sellerNip) {
        Subquery<Integer> other = parent.subquery(Integer.class);
        Root<Supplier> supplier = other.from(Supplier.class);
        other.select(cb.literal(1)).where(
                cb.equal(supplier.get("store"), document.get("store")),
                cb.equal(supplier.get("code"), document.get("supplierCode")),
                cb.equal(cb.length(supplier.get("nip")), 10),
                cb.notLike(supplier.get("nip"), "0%"),
                cb.notEqual(supplier.get("nip"), sellerNip));
        return cb.not(cb.exists(other));
    }

    private static String key(UUID storeId, String code) {
        return storeId + ":" + code;
    }
}
